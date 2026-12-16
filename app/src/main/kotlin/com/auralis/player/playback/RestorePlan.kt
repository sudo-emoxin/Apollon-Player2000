package com.auralis.player.playback

/** Where a restored queue starts, and the position to resume at (0 unless the saved track itself survived). */
internal class RestoreStart(val startIndex: Int, val positionMs: Long)

/**
 * Maps the saved index to the queue that is left after unavailable songs were dropped.
 * [survivorIds] is an in-order subsequence of [savedIds] (the database returns what still exists). Each survivor's
 * original index is recovered by matching in order, so duplicates keep their own positions. Playback resumes at the
 * first survivor at or after the saved index (the last one if none), and the saved position is applied only when that
 * is exactly the saved track.
 */
internal fun planRestoreStart(
    savedIds: List<Long>,
    survivorIds: List<Long>,
    savedIndex: Int,
    savedPositionMs: Long,
): RestoreStart {
    val originalIndexes = ArrayList<Int>(survivorIds.size)
    var next = 0
    savedIds.forEachIndexed { index, id ->
        if (next < survivorIds.size && survivorIds[next] == id) {
            originalIndexes += index
            next++
        }
    }
    val start = originalIndexes.indexOfFirst { it >= savedIndex }.let { if (it == -1) survivorIds.lastIndex else it }
    val position = if (originalIndexes.getOrNull(start) == savedIndex) savedPositionMs else 0L
    return RestoreStart(start.coerceAtLeast(0), position)
}
