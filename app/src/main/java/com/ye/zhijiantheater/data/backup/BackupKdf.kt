package com.ye.zhijiantheater.data.backup

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

enum class BackupKdfProfile(internal val id: Int, internal val memoryKiB: Int, internal val iterations: Int, internal val lanes: Int) {
    STANDARD(1, 65536, 3, 4),
    COMPAT(2, 32768, 4, 1),
}

internal fun interface BackupKdf {
    suspend fun derive(profile: BackupKdfProfile, salt: ByteArray, password: ByteArray, output: ByteArray)
}

internal class Argon2idBackupKdf(
    private val availableHeapBytes: () -> Long = {
        val runtime = Runtime.getRuntime()
        runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
    },
) : BackupKdf {
    override suspend fun derive(profile: BackupKdfProfile, salt: ByteArray, password: ByteArray, output: ByteArray) {
        try {
            require(salt.size == 16 && output.size == 32 && password.isNotEmpty())
            processLock.withLock {
                // BC also allocates block objects and a long array per block. Reserve room for these and GC.
                check(availableHeapBytes() >= profile.memoryKiB * 1280L + 8L * 1024 * 1024) { "可用堆内存不足" }
                val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withMemoryAsKB(profile.memoryKiB)
                    .withIterations(profile.iterations)
                    .withParallelism(profile.lanes)
                    .withSalt(salt)
                    .build()
                try {
                    Argon2BytesGenerator().apply { init(params) }.generateBytes(password, output)
                } catch (oom: OutOfMemoryError) {
                    throw IllegalStateException("可用堆内存不足，请改用兼容档位重试", oom)
                } finally {
                    params.clear()
                }
            }
        } finally {
            password.fill(0)
        }
    }

    private companion object {
        val processLock = Mutex()
    }
}
