package com.auralis.player.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueStoreCodecTest {

    @Test
    fun roundTripKeepsOrderAndDuplicates() {
        val ids = (1L..5_000L).toList() + listOf(7L, 7L, 1L)
        assertEquals(ids, QueueStore.parseIds(QueueStore.encodeIds(ids)))
    }

    @Test
    fun emptyAndNullGiveAnEmptyQueue() {
        assertTrue(QueueStore.parseIds(null).isEmpty())
        assertTrue(QueueStore.parseIds("").isEmpty())
        assertEquals("", QueueStore.encodeIds(emptyList()))
    }

    @Test
    fun malformedEntriesAreSkippedAndTheRestKept() {
        assertEquals(listOf(4L, 5L, 6L), QueueStore.parseIds("4, x ,5,,6"))
        assertTrue(QueueStore.parseIds("abc,,x").isEmpty())
    }
}
