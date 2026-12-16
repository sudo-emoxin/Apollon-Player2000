package com.auralis.player.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs commands on a connection that can drop and come back.
 *
 * - While the connection is live (and nothing is waiting) a command runs at once, synchronously.
 * - If it dropped, the command waits for [reconnect] (which must be bounded and may return null on failure); commands
 *   arriving meanwhile queue behind it and run in arrival order, one at a time, so none overtakes the reconnect.
 * - Before the first connection there is nothing to control, so commands are ignored ([hasEverConnected] is false).
 * - A failed reconnect drops its command; later commands try again, each with its own bounded attempt.
 *
 * Nothing here blocks the calling (main) thread: waiting happens in coroutines launched on [scope].
 */
internal class CommandCoordinator<C : Any>(
    private val scope: CoroutineScope,
    private val live: () -> C?,
    private val hasEverConnected: () -> Boolean,
    private val reconnect: suspend () -> C?,
) {
    private val mutex = Mutex()
    private var pending = 0

    fun run(command: (C) -> Unit) {
        val connected = live()
        if (connected != null && pending == 0) {
            command(connected)
            return
        }
        if (!hasEverConnected()) return
        pending++
        scope.launch {
            try {
                mutex.withLock {
                    val target = reconnect() ?: return@withLock
                    command(target)
                }
            } finally {
                pending--
            }
        }
    }
}
