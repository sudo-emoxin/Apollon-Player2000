package com.auralis.player.data.scanner

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanResilienceTest {

    /** An all-or-nothing store, standing in for a database transaction. */
    private val store = mutableListOf<Int>()
    private val transaction: suspend (suspend () -> Unit) -> Unit = { block ->
        val before = store.toList()
        try {
            block()
        } catch (e: Exception) {
            store.clear()
            store.addAll(before)
            throw e
        }
    }

    @Test
    fun oneFailingWriteCostsOnlyItselfAndLeavesNoDuplicates() = runBlocking {
        val outcome = writeIsolated(listOf(1, 2, 3), transaction) { item ->
            store.add(item)
            check(item != 2) { "write failed" }
            item
        }
        assertEquals(listOf(1, 3), store)
        assertEquals(listOf(1, 3), outcome.written)
        assertEquals(listOf(2), outcome.failed)
    }

    @Test
    fun aThrowingReadIsSkipped() = runBlocking {
        assertNull(awaitBlocking<Int>(2_000) { error("corrupt") })
    }

    @Test
    fun cancellingTheScanStopsWaitingAtOnce() = runBlocking {
        val job = launch(Dispatchers.Default) { awaitBlocking(10_000) { Thread.sleep(500) } }
        delay(50)
        withTimeout(300) { job.cancelAndJoin() }
    }

    @Test
    fun hungCallsNeverExceedTheSlotLimit() = runBlocking {
        val release = CountDownLatch(1)
        val started = AtomicInteger()
        repeat(20) { awaitBlocking(20) { started.incrementAndGet(); release.await() } }
        assertTrue(started.get() <= 8)
        release.countDown()
        assertEquals(1, awaitBlocking(2_000) { 1 })
    }

    @Test
    fun aSlowBlockingCallIsGivenUpOn() = runBlocking {
        assertNull(awaitBlocking(50) { Thread.sleep(2_000); 1 })
        assertEquals(1, awaitBlocking(2_000) { 1 })
    }
}
