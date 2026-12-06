package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.VaultBackupDao
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.workspace.Workspace
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.ye.zhijiantheater.util.TheaterLog

/** Each operation consumes and clears the caller's UTF-8 passphrase bytes. Streams remain caller-owned. */
class VaultBackupManager internal constructor(
    dao: VaultBackupDao,
    private val blobs: VaultBlobStore,
    private val mutationLock: VaultBlobMutationLock,
    private val stagingDir: File,
    private val invalidateImageIndex: () -> Unit,
    kdf: BackupKdf = Argon2idBackupKdf(),
    private val usableSpaceBytes: (File) -> Long = File::getUsableSpace,
    onClearOwnerReplay: suspend (String) -> Unit = {},
    personaDao: com.ye.zhijiantheater.data.local.VaultPersonaDao? = null,
    episodeDao: com.ye.zhijiantheater.data.local.VaultEpisodeDao? = null,
    private val coreDao: com.ye.zhijiantheater.data.local.VaultCoreEventDao? = null,
) {
    private val store = RoomBackupStore(dao, blobs, onClearOwnerReplay, personaDao, episodeDao, coreDao)
    private val archive = BackupArchive(kdf, usableSpaceBytes)

    suspend fun exportBackup(
        source: Workspace, output: OutputStream, password: ByteArray, profile: BackupKdfProfile = BackupKdfProfile.STANDARD,
    ): BackupInspectSummary = withStaging(password) { dir ->
        val owner = source.ownerKey
        require(owner.isNotBlank() && owner == owner.trim() && owner != "__sealed_unclaimed__")
        lockFor(source).withLock {
            mutationLock.withBlobMutation {
                archive.write(output, dir, password, profile, store.snapshot(source)) { requireNotNull(blobs.resolveBlobFile(it)) }
            }
        }
    }

    suspend fun inspectBackup(input: InputStream, password: ByteArray): BackupInspectSummary =
        withStaging(password) { dir ->
            val staged = archive.stage(input, dir, password, materializeBlobs = false)
            val acceptsCore = coreDao != null
            require(staged.payload.requiredFormatVersion() < 3 || acceptsCore) {
                "当前版本不支持活体记忆备份"
            }
            staged.summary
        }

    suspend fun restoreBackup(
        target: Workspace, input: InputStream, password: ByteArray, beforeCommitHook: suspend () -> Unit = {},
    ) = restoreBackup(target, input, password, null, beforeCommitHook)

    suspend fun restoreBackup(
        target: Workspace, input: InputStream, password: ByteArray, expected: BackupInspectSummary?,
        beforeCommitHook: suspend () -> Unit = {},
    ) = restoreBackup(target, input, password, expected, BackupRestoreMode.REPLACE, beforeCommitHook)

    suspend fun restoreBackup(
        target: Workspace, input: InputStream, password: ByteArray, expected: BackupInspectSummary? = null,
        mode: BackupRestoreMode, beforeCommitHook: suspend () -> Unit = {},
    ): BackupInspectSummary = withStaging(password) { dir ->
        require(target is Workspace.Local && target.ownerKey == target.ownerKey.trim())
        val staged = archive.stage(input, dir, password, materializeBlobs = true)
        val acceptsCore = coreDao != null
        require(staged.payload.requiredFormatVersion() < 3 || acceptsCore) {
            "当前版本不支持活体记忆备份"
        }
        require(expected == null || staged.summary == expected) { "所选备份已变化，请重新校验" }
        withContext(NonCancellable) {
            lockFor(target).withLock {
                mutationLock.withBlobMutation {
                    // Room switches references only after all content-addressed files have been verified and published.
                    for (blob in staged.blobs) {
                        check(usableSpaceBytes(dir) >= blob.sizeBytes) { "Blob 发布空间不足" }
                        dir.resolve(blob.sha256).inputStream().use { blobs.writeVerifiedBlob(blob.sha256, it, blob.sizeBytes) }
                    }
                    store.restore(target, staged.payload, mode, beforeCommitHook)
                    invalidateImageIndex()
                }
            }
        }
        staged.summary
    }

    private suspend fun <T> withStaging(password: ByteArray, block: suspend (File) -> T): T = try {
        withContext(Dispatchers.IO) {
            require(password.isNotEmpty())
            Files.createDirectories(stagingDir.toPath())
            val directory = Files.createTempDirectory(stagingDir.toPath(), "bundle-").toFile()
            try {
                block(directory)
            } finally {
                if (directory.exists() && !directory.deleteRecursively()) {
                    TheaterLog.w("Backup", "staging_cleanup_incomplete")
                }
            }
        }
    } finally {
        password.fill(0)
    }

    private companion object {
        // Fixed stripes keep maintenance locks process-wide without retaining old workspace identifiers.
        val maintenance = Array(32) { Mutex() }
        fun lockFor(workspace: Workspace) = maintenance[Math.floorMod(workspace.ownerKey.hashCode(), maintenance.size)]
    }
}
