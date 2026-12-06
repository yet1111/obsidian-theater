package com.ye.zhijiantheater.data.vault

fun interface VaultTransactionRunner {
    /** Runs the block once and returns after the transaction commits. */
    suspend fun inTransaction(block: suspend () -> Unit)

    suspend fun <T> run(block: suspend () -> T): T {
        var result: Result<T>? = null
        inTransaction { result = Result.success(block()) }
        return checkNotNull(result) { "事务未执行" }.getOrThrow()
    }

    companion object {
        val DIRECT: VaultTransactionRunner = object : VaultTransactionRunner {
            override suspend fun inTransaction(block: suspend () -> Unit) = block()
        }
    }
}
