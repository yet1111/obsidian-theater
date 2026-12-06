package com.ye.zhijiantheater.data.vault

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SessionScopeKey(val owner: String, val book: String, val session: String)

internal class SessionExecutionGate {
    private class State(val lock: Mutex = Mutex(), var foreground: String? = null, var background: Job? = null)
    private val states = ConcurrentHashMap<SessionScopeKey, State>()
    private fun state(key: SessionScopeKey) = states.computeIfAbsent(key) { State() }

    suspend fun <T> serial(key: SessionScopeKey, block: suspend () -> T): T = state(key).lock.withLock { block() }

    suspend fun <T> edit(key: SessionScopeKey, block: suspend () -> T): T = serial(key) {
        check(state(key).foreground == null) { "当前回合正在生成中，请等待结束或中止后再修改记忆" }
        block()
    }

    suspend fun <T> revise(key: SessionScopeKey, block: suspend () -> T): T = edit(key) {
        block().also { state(key).background?.cancel() }
    }

    suspend fun <T : Any> background(key: SessionScopeKey, validate: suspend () -> Boolean, send: suspend () -> T): T? =
        coroutineScope {
            val call = async(Dispatchers.IO, start = CoroutineStart.LAZY) { send() }
            try {
                val admitted = serial(key) {
                    if (!validate()) return@serial false
                    state(key).background = call
                    call.start()
                    true
                }
                if (admitted) call.await() else null
            } finally {
                call.cancel()
                withContext(NonCancellable) { serial(key) {
                    if (state(key).background === call) state(key).background = null
                } }
            }
        }

    suspend fun reserve(key: SessionScopeKey, id: String) = edit(key) { state(key).foreground = id }
    suspend fun verify(key: SessionScopeKey, id: String, validate: suspend () -> Boolean) = serial(key) {
        check(state(key).foreground == id && validate()) { "历史已修订，请重新发送" }
    }
    suspend fun release(key: SessionScopeKey, id: String) = serial(key) {
        if (state(key).foreground == id) state(key).foreground = null
    }
}
