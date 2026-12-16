package com.auralis.player.data.repository

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Result limits of the main Search, unchanged from the SQL versions they replace. */
internal const val SEARCH_SONG_LIMIT = 200
internal const val SEARCH_ALBUM_LIMIT = 50
internal const val SEARCH_ARTIST_LIMIT = 50

/**
 * Case-insensitive "contains" over any of [texts], with the same Unicode handling as [matchesSearch]
 * (SQLite's LIKE only ignores case for ASCII). The query is literal text; blank matches everything.
 */
internal fun matchesAnyText(query: String, vararg texts: String?): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return texts.any { it != null && it.contains(needle, ignoreCase = true) }
}

/**
 * Live search over a table's text [rows] (already in display order): the first [limit] rows matching the newest of
 * [queries]. The rows are read from the database once while this flow is collected, not once per keystroke; each new
 * query only re-filters them in memory, and a newer query cancels the previous one. A blank query yields an empty list.
 * The rows are released shortly after collection stops. Equal results are not emitted again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <Row> liveMatches(
    queries: Flow<String>,
    rows: Flow<List<Row>>,
    limit: Int,
    matches: (Row, String) -> Boolean,
): Flow<List<Row>> = channelFlow {
    val shared = rows.distinctUntilChanged().stateIn(this, SharingStarted.WhileSubscribed(2_000), null)
    queries.map { it.trim() }.distinctUntilChanged().flatMapLatest { query ->
        if (query.isEmpty()) {
            flowOf(emptyList())
        } else {
            shared.filterNotNull()
                .map { list -> list.asSequence().filter { matches(it, query) }.take(limit).toList() }
                .distinctUntilChanged()
        }
    }.distinctUntilChanged().collect { send(it) }
}.flowOn(Dispatchers.Default)
