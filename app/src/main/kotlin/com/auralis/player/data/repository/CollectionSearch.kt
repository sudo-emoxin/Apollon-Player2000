package com.auralis.player.data.repository

/** Ids per `IN (...)` query: well under SQLite's bound-parameter limit (999 on older Android versions). */
internal const val SONG_ID_CHUNK = 200

/**
 * The collection search, kept exactly as it behaved before paging: a case-insensitive "contains" over the title,
 * artist and album using Kotlin's full Unicode case handling (SQLite's LIKE only folds ASCII). The text is taken
 * literally, so `%` and `_` are ordinary characters. A blank query matches everything.
 */
internal fun matchesSearch(title: String?, artistName: String?, albumTitle: String?, query: String): Boolean =
    matchesAnyText(query, title, artistName, albumTitle)

/** One page of an in-memory, already ordered id list; [key] is the index of the first id. */
internal class IdPage(val ids: List<Long>, val prevKey: Int?, val nextKey: Int?)

internal fun idPage(all: List<Long>, key: Int?, loadSize: Int): IdPage {
    val start = (key ?: 0).coerceIn(0, all.size)
    val end = minOf(start + loadSize, all.size)
    return IdPage(
        ids = all.subList(start, end),
        prevKey = if (start == 0) null else maxOf(0, start - loadSize),
        nextKey = if (end >= all.size) null else end,
    )
}
