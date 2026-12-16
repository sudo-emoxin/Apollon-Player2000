package com.auralis.player.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSearchTest {

    private fun hit(title: String, query: String, artist: String? = null, album: String? = null) =
        matchesSearch(title, artist, album, query)

    @Test
    fun caseInsensitiveAcrossAlphabets() {
        assertTrue(hit("Hello World", "WORLD"))
        assertTrue(hit("\u03a3\u03af\u03c3\u03c5\u03c6\u03bf\u03c2", "\u03a3\u038a\u03a3\u03a5\u03a6\u039f\u03a3")) // Greek
        assertTrue(hit("\u041f\u0440\u0438\u0432\u0435\u0442, \u043c\u0438\u0440", "\u043f\u0440\u0438\u0432\u0435\u0442")) // Cyrillic
        assertTrue(hit("\u041f\u0420\u0418\u0412\u0415\u0422", "\u043f\u0440\u0438\u0432\u0435\u0442"))
        assertTrue(hit("Caf\u00e9 del Mar", "CAF\u00c9")) // accented
        assertTrue(hit("\u00c4rger", "\u00e4rger"))
        assertTrue(hit("\u0627\u0645\u06cc\u0631 \u06a9\u0628\u06cc\u0631", "\u06a9\u0628\u06cc\u0631")) // Persian
        assertTrue(hit("\u0645\u062d\u0645\u062f \u0639\u0628\u062f\u0647", "\u0639\u0628\u062f\u0647")) // Arabic
    }

    @Test
    fun searchesTitleArtistAndAlbum() {
        assertTrue(hit("x", "moon", artist = "Moonlight"))
        assertTrue(hit("x", "abbey", album = "Abbey Road"))
        assertFalse(hit("x", "zzz", artist = "a", album = "b"))
    }

    @Test
    fun specialCharactersAreLiteral() {
        assertTrue(hit("100% Pure", "100%"))
        assertFalse(hit("100 Pure", "100%"))
        assertTrue(hit("a_b", "a_b"))
        assertFalse(hit("axb", "a_b"))
    }

    @Test
    fun blankQueryMatchesEverythingAndWhitespaceIsTrimmed() {
        assertTrue(hit("anything", "   "))
        assertTrue(hit("Hello", "  hello  "))
        assertTrue(matchesSearch(null, null, null, ""))
        assertFalse(matchesSearch(null, null, null, "a"))
    }

    @Test
    fun pagesCoverEveryIdOnceWithNoGaps() {
        for (size in listOf(0, 1, 79, 80, 81, 160, 5_001)) {
            val all = (1L..size.toLong()).toList()
            val seen = ArrayList<Long>()
            var key: Int? = null
            do {
                val page = idPage(all, key, 80)
                seen += page.ids
                key = page.nextKey
            } while (key != null)
            assertEquals("size $size", all, seen)
        }
    }

    @Test
    fun exactFullPageEndsWithoutAnExtraPage() {
        val all = (1L..80L).toList()
        assertNull(idPage(all, null, 80).nextKey)
        assertEquals(80, idPage(all, 0, 80).ids.size)
    }

    @Test
    fun partialFinalPageAndPreviousKeys() {
        val all = (1L..100L).toList()
        val last = idPage(all, 80, 80)
        assertEquals(20, last.ids.size)
        assertNull(last.nextKey)
        assertEquals(0, last.prevKey)
        assertNull(idPage(all, 0, 80).prevKey)
    }

    @Test
    fun anOutOfRangeKeyAfterDeletionsGivesAnEmptyLastPage() {
        val page = idPage((1L..10L).toList(), 500, 80)
        assertTrue(page.ids.isEmpty())
        assertNull(page.nextKey)
    }
}
