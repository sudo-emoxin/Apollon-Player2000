package com.auralis.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeTimingTest {

    @Test
    fun sleepsUntilJustBeforeTheFadeWindow() {
        // 4:00 track, 8 s fade, at 0:10 -> fade opens at 3:52; wakes about 300 ms earlier, capped at 10 s.
        assertEquals(10_000L, idleTickDelayMs(240_000, 10_000, 8_000))
        // 3 s before the window opens
        assertEquals(2_700L, idleTickDelayMs(240_000, 229_000, 8_000))
    }

    @Test
    fun polls_fast_once_inside_the_window() {
        assertEquals(100L, idleTickDelayMs(240_000, 233_000, 8_000))
    }

    @Test
    fun shortTracksGetAProportionallyShorterFadeAndTooShortOnesNone() {
        // 6 s track -> fade = 3 s, window opens at 3 s
        assertEquals(100L, idleTickDelayMs(6_000, 2_900, 8_000)) // inside the window (0.1 s left before it)
        assertEquals(2_700L, idleTickDelayMs(6_000, 0, 8_000))   // wait until 3 s, minus the safety margin
        // 1.5 s track -> fade 750 ms < 1 s minimum: never crossfades, so no need to poll quickly
        assertEquals(10_000L, idleTickDelayMs(1_500, 0, 8_000))
    }

    @Test
    fun unknownDurationRechecksSoon() {
        assertEquals(1_000L, idleTickDelayMs(0, 0, 8_000))
    }

    @Test
    fun fasterPlaybackShortensTheSleepInWallTime() {
        val normal = idleTickDelayMs(240_000, 226_000, 8_000, speed = 1f)  // 6 s of media before the window
        val double = idleTickDelayMs(240_000, 226_000, 8_000, speed = 2f)
        assertTrue(double < normal)
        assertEquals(2_700L, double)
    }

    @Test
    fun neverLongerThanTheCapNeverShorterThanTheFloor() {
        for (position in 0L..240_000L step 1_000L) {
            val d = idleTickDelayMs(240_000, position, 8_000)
            assertTrue("at $position: $d", d in 100L..10_000L)
        }
    }

    @Test
    fun wakeUpsPerTrackDropFromHundredsToAHandful() {
        // Simulate one 4-minute track played start to finish, counting how often the engine looks at the player.
        var position = 0L
        var wakeups = 0
        val windowOpens = 240_000L - 8_000L
        while (position < windowOpens) {
            val delay = idleTickDelayMs(240_000, position, 8_000)
            position += delay
            wakeups++
        }
        val oldWakeups = 240_000 / 100 // every 100 ms
        assertTrue("new $wakeups vs old $oldWakeups", wakeups < 40 && wakeups < oldWakeups / 50)
    }
}
