package com.auralis.player.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class RestorePlanTest {

    @Test
    fun nothingMissingKeepsIndexAndPosition() {
        val plan = planRestoreStart(listOf(10, 20, 30), listOf(10, 20, 30), savedIndex = 1, savedPositionMs = 5_000)
        assertEquals(1, plan.startIndex)
        assertEquals(5_000L, plan.positionMs)
    }

    @Test
    fun savedTrackDeletedMovesToTheNextSurvivorFromTheStart() {
        // 20 (the saved track) is gone; playback resumes at 30 and the old position no longer applies.
        val plan = planRestoreStart(listOf(10, 20, 30, 40), listOf(10, 30, 40), savedIndex = 1, savedPositionMs = 5_000)
        assertEquals(1, plan.startIndex)
        assertEquals(0L, plan.positionMs)
    }

    @Test
    fun earlierTracksMissingShiftTheIndexButKeepThePosition() {
        // 10 is gone, the saved track 30 survives at new index 1.
        val plan = planRestoreStart(listOf(10, 20, 30), listOf(20, 30), savedIndex = 2, savedPositionMs = 7_000)
        assertEquals(1, plan.startIndex)
        assertEquals(7_000L, plan.positionMs)
    }

    @Test
    fun everythingAfterTheSavedIndexMissingFallsBackToTheLastSurvivor() {
        val plan = planRestoreStart(listOf(1, 2, 3, 4), listOf(1, 2), savedIndex = 3, savedPositionMs = 9_000)
        assertEquals(1, plan.startIndex)
        assertEquals(0L, plan.positionMs)
    }

    @Test
    fun duplicateEntriesKeepTheirOwnPositions() {
        // The same song twice: index 2 is the second copy and must map to survivor index 1.
        val plan = planRestoreStart(listOf(7, 8, 7), listOf(7, 7), savedIndex = 2, savedPositionMs = 1_000)
        assertEquals(1, plan.startIndex)
        assertEquals(1_000L, plan.positionMs)
    }

    @Test
    fun anOutOfRangeSavedIndexIsSafe() {
        assertEquals(1, planRestoreStart(listOf(1, 2), listOf(1, 2), savedIndex = 99, savedPositionMs = 5).startIndex)
        assertEquals(0, planRestoreStart(listOf(1, 2), listOf(1, 2), savedIndex = -5, savedPositionMs = 5).startIndex)
    }
}
