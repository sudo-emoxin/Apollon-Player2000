package com.auralis.player.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CommandCoordinatorTest {

    private class Conn(val id: Int)

    /** A scripted connection: tests flip [connected] to simulate the service going away. */
    private class Harness(var everConnected: Boolean = true, private val reconnectDelayMs: Long = 30) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var current: Conn? = Conn(1)
        val applied = java.util.Collections.synchronizedList(ArrayList<String>())
        val reconnects = AtomicInteger()
        var failReconnects = false
        val coordinator = CommandCoordinator<Conn>(
            scope = scope,
            live = { current },
            hasEverConnected = { everConnected },
            reconnect = {
                reconnects.incrementAndGet()
                // Only creating a connection takes time; an already restored one is returned at once, as in the app.
                if (current == null) delay(reconnectDelayMs)
                if (failReconnects) null else (current ?: Conn(reconnects.get() + 1).also { current = it })
            },
        )
        fun send(name: String) = coordinator.run { applied += "$name@${it.id}" }
        fun disconnect() { current = null }
    }

    private fun Harness.settle() = runBlocking { delay(300) }

    @Test
    fun liveConnectionRunsTheCommandSynchronously() {
        val h = Harness()
        h.send("play")
        assertEquals(listOf("play@1"), h.applied) // no waiting at all
        assertEquals(0, h.reconnects.get())
    }

    @Test
    fun firstCommandAfterADisconnectIsNotLostAndOrderIsKept() {
        val h = Harness()
        h.disconnect()
        h.send("play"); h.send("next"); h.send("shuffle"); h.send("speed")
        h.settle()
        assertEquals(listOf("play@2", "next@2", "shuffle@2", "speed@2"), h.applied)
    }

    @Test
    fun onlyOneNewConnectionIsCreatedForABurst() {
        val h = Harness()
        h.disconnect()
        repeat(5) { h.send("c$it") }
        h.settle()
        assertEquals(5, h.applied.size)
        assertEquals("all commands ran on the same single new connection", setOf("2"), h.applied.map { it.substringAfter('@') }.toSet())
    }

    @Test
    fun commandsAreIgnoredBeforeTheFirstConnection() {
        val h = Harness(everConnected = false).also { it.current = null }
        h.send("play")
        h.settle()
        assertTrue(h.applied.isEmpty())
        assertEquals(0, h.reconnects.get())
    }

    @Test
    fun aFailedReconnectDropsItsCommandsWithoutLooping() {
        val h = Harness()
        h.disconnect(); h.failReconnects = true
        h.send("play"); h.send("next")
        h.settle()
        assertTrue(h.applied.isEmpty())
        assertEquals("each queued command made exactly one bounded attempt", 2, h.reconnects.get())
    }

    @Test
    fun laterCommandsRecoverAfterAnEarlierReconnectFailed() {
        val h = Harness()
        h.disconnect(); h.failReconnects = true
        h.send("lost")
        h.settle()
        h.failReconnects = false
        h.send("play")
        h.settle()
        assertEquals(listOf("play@${h.current!!.id}"), h.applied)
    }

    @Test
    fun aCommandSentWhileReconnectingQueuesBehindIt() {
        val h = Harness(reconnectDelayMs = 100)
        h.disconnect()
        h.send("first")
        runBlocking { delay(20) } // the first reconnect is still running
        h.send("second")
        h.settle(); runBlocking { delay(200) }
        assertEquals(listOf("first", "second"), h.applied.map { it.substringBefore('@') })
    }

    @Test
    fun theConnectionDroppingAgainRunsLaterCommandsOnTheNewOne() {
        val h = Harness()
        h.disconnect()
        h.send("a"); h.settle()
        h.disconnect()
        h.send("b"); h.settle()
        assertEquals(listOf("a", "b"), h.applied.map { it.substringBefore('@') })
        assertTrue(h.applied[0].substringAfter('@') != h.applied[1].substringAfter('@'))
    }

    @Test
    fun nothingBlocksTheCallingThread() {
        val h = Harness(reconnectDelayMs = 500)
        h.disconnect()
        val t0 = System.nanoTime()
        repeat(10) { h.send("c$it") }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("send() took $ms ms while a 500 ms reconnect was pending", ms < 100)
        runBlocking { withTimeout(5_000) { while (h.applied.size < 10) delay(20) } }
    }
}
