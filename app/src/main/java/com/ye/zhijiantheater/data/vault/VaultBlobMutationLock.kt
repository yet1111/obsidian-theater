package com.ye.zhijiantheater.data.vault

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class VaultBlobMutationLock {
    private val mutex = Mutex()
    suspend fun <T> withBlobMutation(block: suspend () -> T): T = mutex.withLock { block() }
}
