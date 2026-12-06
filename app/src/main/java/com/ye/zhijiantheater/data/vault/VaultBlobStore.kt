package com.ye.zhijiantheater.data.vault

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class VaultBlobIntegrityException(message: String) : IOException(message)

data class VaultBlobStats(val fileCount: Int, val totalBytes: Long)

class VaultBlobStore(private val blobsDir: File) {
    constructor(context: Context) : this(File(context.filesDir, "vault/blobs"))

    fun hasBlob(sha256: String): Boolean = resolveBlobFile(sha256) != null

    fun resolveBlobFile(sha256: String): File? =
        blobFile(sha256).takeIf { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }

    fun writeVerifiedBlob(
        expectedSha256: String,
        input: InputStream,
        maxBytes: Long = DEFAULT_MAX_BLOB_BYTES,
    ): File {
        blobFile(expectedSha256)
        return publishBlob(input, maxBytes, expectedSha256).second
    }

    fun writeBlob(input: InputStream, maxBytes: Long = DEFAULT_MAX_BLOB_BYTES): Pair<String, File> =
        publishBlob(input, maxBytes, null)

    private fun publishBlob(input: InputStream, maxBytes: Long, expectedSha256: String?): Pair<String, File> = gcLock.read {
        require(maxBytes >= 0) { "Negative blob size limit" }
        Files.createDirectories(blobsDir.toPath())
        val tmp = File(blobsDir, ".tmp-" + UUID.randomUUID())
        Files.createFile(tmp.toPath())
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileOutputStream(tmp).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > maxBytes - total) throw VaultBlobIntegrityException("Blob exceeds size limit")
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    total += count
                }
                output.fd.sync()
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha256 != null && sha256 != expectedSha256) throw VaultBlobIntegrityException("Blob digest mismatch")
            val target = blobFile(sha256)
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                if (!tmp.renameTo(target)) throw IOException("Unable to publish verified blob", e)
            }
            sha256 to target
        } finally {
            Files.deleteIfExists(tmp.toPath())
        }
    }

    fun pruneUnreferenced(referencedSha256s: Set<String>): Int = gcLock.write {
        val cutoff = System.currentTimeMillis() - TEMP_GRACE_MS
        regularFiles().count { file ->
            val orphan = SHA256_RE.matches(file.name) && file.name !in referencedSha256s
            val abandoned = file.name.startsWith(".tmp-") && file.lastModified() <= cutoff
            (orphan || abandoned) && Files.deleteIfExists(file.toPath())
        }
    }

    fun stats(): VaultBlobStats {
        val blobs = regularFiles().filter { SHA256_RE.matches(it.name) }
        return VaultBlobStats(blobs.size, blobs.sumOf { it.length() })
    }

    private fun regularFiles(): List<File> {
        if (Files.notExists(blobsDir.toPath())) return emptyList()
        val files = blobsDir.listFiles() ?: throw IOException("Unable to list blob directory")
        return files.filter { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    }

    private fun blobFile(sha256: String): File {
        if (!SHA256_RE.matches(sha256)) throw VaultBlobIntegrityException("Invalid blob digest")
        return File(blobsDir, sha256)
    }

    companion object {
        const val DEFAULT_MAX_BLOB_BYTES = 25L * 1024 * 1024
        private const val TEMP_GRACE_MS = 60L * 60 * 1000
        private val SHA256_RE = Regex("^[0-9a-f]{64}$")
        private val gcLock = ReentrantReadWriteLock()
    }
}
