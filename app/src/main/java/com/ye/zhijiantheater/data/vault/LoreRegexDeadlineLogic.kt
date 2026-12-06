package com.ye.zhijiantheater.data.vault

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

private class RegexDeadlineExceeded : RuntimeException()

private class DeadlineCharSequence(private val delegate: CharSequence, private val deadlineNs: Long) : CharSequence {
    private var reads = 0
    override val length get() = delegate.length
    override fun get(index: Int): Char {
        if ((reads++ and 255) == 0 && System.nanoTime() - deadlineNs >= 0) throw RegexDeadlineExceeded()
        return delegate[index]
    }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        DeadlineCharSequence(delegate.subSequence(startIndex, endIndex), deadlineNs)
    override fun toString() = delegate.toString()
}

internal object LoreRegexDeadlineLogic {
    private const val MAX_WORKERS = 8
    private const val MAX_LEAKED_WORKERS = 6
    private val leakedWorkers = AtomicInteger(0)

    // Android ICU copies CharSequence to String and may ignore interrupt().
    // Keep a bounded elastic daemon pool so up to a few stuck patterns cannot starve healthy lore matches.
    private val workers = ThreadPoolExecutor(
        0, MAX_WORKERS, 15, TimeUnit.SECONDS, SynchronousQueue(),
        { task -> Thread(task, "vault-lore-regex").apply { isDaemon = true } },
    )

    fun <T : Any> evaluate(text: String, deadlineNs: Long, match: (CharSequence) -> T): T? {
        if (deadlineNs - System.nanoTime() <= 0 || leakedWorkers.get() >= MAX_LEAKED_WORKERS) return null
        val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
        val future = try {
            workers.submit(Callable {
                try {
                    if (deadlineNs - System.nanoTime() <= 0) throw RegexDeadlineExceeded()
                    match(DeadlineCharSequence(text, deadlineNs))
                } finally {
                    if (abandoned.get()) leakedWorkers.decrementAndGet()
                }
            })
        } catch (busy: RejectedExecutionException) {
            return null
        }
        return try {
            val remaining = deadlineNs - System.nanoTime()
            if (remaining <= 0) throw TimeoutException()
            future.get(remaining, TimeUnit.NANOSECONDS)
        } catch (expired: TimeoutException) {
            if (!future.isDone && abandoned.compareAndSet(false, true)) {
                leakedWorkers.incrementAndGet()
                if (future.isDone && abandoned.compareAndSet(true, false)) {
                    leakedWorkers.decrementAndGet()
                }
            }
            future.cancel(true)
            null
        } catch (interrupted: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (failed: ExecutionException) {
            val cause = failed.cause ?: throw failed
            if (cause is RegexDeadlineExceeded) null else throw cause
        }
    }
}
