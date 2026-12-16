package com.auralis.player.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntranceTrackerTest {
    @Test
    fun aKeyOnlyPlaysItsEntranceOnce() {
        val tracker = EntranceTracker()
        assertTrue(tracker.consume("row_1"))
        assertFalse(tracker.consume("row_1"))
    }

    @Test
    fun differentKeysAreIndependent() {
        val tracker = EntranceTracker()
        assertTrue(tracker.consume("row_1"))
        assertTrue(tracker.consume("row_2"))
    }

    @Test
    fun eachTrackerStartsEmpty() {
        assertTrue(EntranceTracker().consume("row_1"))
        assertTrue(EntranceTracker().consume("row_1"))
    }

    @Test
    fun motionTimingsStayInsideTheDocumentedRange() {
        assertTrue(Motion.Quick in 90..150)
        assertTrue(Motion.Short in 150..250)
        assertTrue(Motion.Medium in 200..300)
        assertTrue(Motion.Long in 300..400)
        assertTrue(Motion.StaggerStepMs * Motion.MaxStaggered <= 300)
    }
}
