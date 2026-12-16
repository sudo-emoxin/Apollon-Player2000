package com.auralis.player.data.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LiveSearchTest {

    private class Row(val id: Long, val title: String, val artist: String? = null, val composer: String? = null)

    private fun match(r: Row, q: String) = matchesAnyText(q, r.title, r.artist, r.composer)

    @Test
    fun unicodeCaseInsensitiveAcrossScriptsAndFields() {
        assertTrue(matchesAnyText("\u0645\u062d\u0645\u062f", "\u0645\u062d\u0645\u062f \u0639\u0628\u062f\u0647"))      // Arabic
        assertTrue(matchesAnyText("\u06a9\u0628\u06cc\u0631", null, "\u0627\u0645\u06cc\u0631 \u06a9\u0628\u06cc\u0631")) // Persian, artist field
        assertTrue(matchesAnyText("\u03c3\u03af\u03c3\u03c5\u03c6\u03bf\u03c2", "\u03a3\u038a\u03a3\u03a5\u03a6\u039f\u03a3")) // Greek
        assertTrue(matchesAnyText("\u043f\u0440\u0438\u0432\u0435\u0442", "\u041f\u0420\u0418\u0412\u0415\u0422"))        // Cyrillic
        assertTrue(matchesAnyText("CAF\u00c9", "caf\u00e9 del mar"))                                                      // accents
        assertTrue(matchesAnyText("bach", null, null, "J. S. Bach"))                                                      // composer field
        assertFalse(matchesAnyText("zzz", "abc", null, "def"))
    }

    @Test
    fun specialCharactersAreLiteralAndBlankMatchesAll() {
        assertTrue(matchesAnyText("50%", "Top 50% hits"))
        assertFalse(matchesAnyText("50%", "Top 500 hits"))
        assertTrue(matchesAnyText("a_b", "a_b"))
        assertFalse(matchesAnyText("a_b", "axb"))
        assertTrue(matchesAnyText("   ", "anything"))
    }

    @Test
    fun rowsAreReadOnceForManyQueriesAndNewestQueryWins() = runBlocking {
        val reads = AtomicInteger()
        val rows = flow {
            reads.incrementAndGet()
            emit(listOf(Row(1, "Moon River"), Row(2, "Moonlight"), Row(3, "\u041b\u0443\u043d\u0430"), Row(4, "Sun")))
            kotlinx.coroutines.awaitCancellation()
        }
        val queries = MutableStateFlow("")
        val results = ArrayList<List<Long>>()
        val job = launch {
            liveMatches(queries, rows, limit = 10, matches = ::match).collect { results += it.map(Row::id) }
        }
        for (q in listOf("m", "mo", "moo", "moon", "moonl")) { queries.value = q; delay(20) }
        queries.value = "\u043b\u0443\u043d\u0430"; delay(100)
        job.cancelAndJoin()
        assertEquals("rows read from the database once", 1, reads.get())
        assertEquals(listOf(3L), results.last())
        assertTrue(results.contains(listOf(2L)))                                    // "moonl" -> Moonlight
    }

    @Test
    fun blankQueryGivesEmptyAndLimitAndOrderAreKept() = runBlocking {
        val rows = MutableStateFlow(listOf(Row(5, "Ab"), Row(2, "Ac"), Row(9, "Ad"), Row(1, "Ae")))
        val q = MutableStateFlow("")
        assertEquals(emptyList<Long>(), liveMatches(q, rows, 2, ::match).first().map(Row::id))
        q.value = "a"
        assertEquals(listOf(5L, 2L), withTimeout(2_000) { liveMatches(q, rows, 2, ::match).first { it.isNotEmpty() } }.map(Row::id))
    }

    @Test
    fun cancellingTheCollectorStopsTheSearch() = runBlocking {
        val completed = CompletableDeferred<Unit>()
        val rows = flow { emit(listOf(Row(1, "x"))); kotlinx.coroutines.awaitCancellation() }
            .onCompletion { completed.complete(Unit) }
        val job = launch { liveMatches(MutableStateFlow("x"), rows, 5, ::match).collect { } }
        delay(100)
        job.cancelAndJoin()
        withTimeout(5_000) { completed.await() } // the row source is released after the 2 s stop timeout
    }

    @Test
    fun aLargeLibraryFiltersQuickly() = runBlocking {
        val big = List(50_000) { Row(it.toLong(), "Song $it", "Artist ${it % 500}", null) }
        val t0 = System.nanoTime()
        val found = withTimeout(10_000) {
            liveMatches(MutableStateFlow("artist 499"), MutableStateFlow(big), 200, ::match).first { it.isNotEmpty() }
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(100, found.size) // 50,000 / 500 songs have "Artist 499"
        assertTrue("took $ms ms", ms < 5_000)
    }
}
