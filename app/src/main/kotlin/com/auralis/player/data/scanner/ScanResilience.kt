package com.auralis.player.data.scanner

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

class IsolatedWrites<T, R>(val written: List<R>, val failed: List<T>)

/**
 * Writes [items] in one transaction. If that fails (and so rolls back), each item is retried in its own
 * transaction, so one bad row costs only itself. [transaction] must be atomic for this to be safe.
 * Results are reported only for writes that committed.
 */
suspend fun <T, R> writeIsolated(
    items: List<T>,
    transaction: suspend (suspend () -> Unit) -> Unit,
    write: suspend (T) -> R,
): IsolatedWrites<T, R> {
    suspend fun attempt(group: List<T>): List<R>? = try {
        val results = ArrayList<R>(group.size)
        transaction { for (item in group) results.add(write(item)) }
        results
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    attempt(items)?.let { return IsolatedWrites(it, emptyList()) }
    val written = ArrayList<R>()
    val failed = ArrayList<T>()
    for (item in items) {
        val result = attempt(listOf(item))
        if (result == null) failed.add(item) else written.addAll(result)
    }
    return IsolatedWrites(written, failed)
}

private const val MAX_BLOCKING_CALLS = 8

/**
 * Blocking calls get their own bounded slice of threads. A slot is freed only when the call really returns,
 * so hung calls can never pile up beyond [MAX_BLOCKING_CALLS], and they do not starve Dispatchers.IO.
 */
private val blockingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(MAX_BLOCKING_CALLS))
private val blockingSlots = Semaphore(MAX_BLOCKING_CALLS)

/**
 * Runs a blocking call that cannot be interrupted (the platform tag reader) and stops waiting after
 * [timeoutMs], returning null. The abandoned call keeps its thread until it returns on its own. Also null when
 * the call throws, or when every slot stays occupied for the whole timeout. Cancellation is passed through.
 */
suspend fun <T> awaitBlocking(timeoutMs: Long, block: () -> T): T? {
    withTimeoutOrNull(timeoutMs) { blockingSlots.acquire() } ?: return null
    // blockingScope is never cancelled, so the finally always runs and returns the slot.
    val work = blockingScope.async {
        try {
            runCatching(block).getOrNull()
        } finally {
            blockingSlots.release()
        }
    }
    return withTimeoutOrNull(timeoutMs) { work.await() }
}
