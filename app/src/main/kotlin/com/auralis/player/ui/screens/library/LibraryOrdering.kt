package com.auralis.player.ui.screens.library

import com.auralis.player.domain.model.Album
import com.auralis.player.domain.model.Artist
import com.auralis.player.domain.model.Song
import com.auralis.player.domain.util.releaseSortKey
import com.auralis.player.settings.AlbumSort
import com.auralis.player.settings.ArtistSort
import com.auralis.player.settings.SongSort
import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/**
 * Pure sorting and genre filtering for the Library tabs (no Android or Compose dependencies,
 * so it is unit-testable). Rules shared by every category:
 *  - text sorts use the locale's [Collator] (accents, Persian) and put blank/missing values last;
 *  - "release year" is chronological, OLDEST FIRST, and items with no date go last;
 *  - ties fall back to the item's name so the order is always deterministic.
 */

/** Genre-filter value for items whose metadata has no genre. `null` means "All Genres". */
const val UNKNOWN_GENRE = "\u0000unknown-genre"

// --- Comparators -------------------------------------------------------------

// Text sorts compare precomputed collation keys instead of calling Collator.compare (and trimming two strings)
// on every one of the ~n*log(n) comparisons: each string's key is built once, then keys are compared bytewise.
// The order is exactly the Collator's (CollationKey ordering is defined to match Collator.compare), but a
// 10,000-song sort - run on the main thread whenever the song list changes - does far less work.

/** The collation key of [text], or null when it is blank or missing (such values always sort last). */
private fun sortKey(collator: Collator, text: String?): CollationKey? =
    text?.trim()?.takeIf { it.isNotEmpty() }?.let(collator::getCollationKey)

private val keyComparator: Comparator<CollationKey?> = Comparator { a, b ->
    when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b)
    }
}

private class SongKeys(val song: Song, val title: CollationKey?, val artist: CollationKey?, val album: CollationKey?)
private class AlbumKeys(val album: Album, val title: CollationKey?, val artist: CollationKey?)
private class ArtistKeys(val artist: Artist, val name: CollationKey?)

/** ISO-like keys ("2017" < "2017-07" < "2017-07-27") ascending, null last. */
private val releaseKeyComparator: Comparator<String?> = Comparator { a, b ->
    when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b)
    }
}

private fun yearKey(year: Int?): String? =
    year?.takeIf { it in 1000..2999 }?.let { "%04d".format(Locale.ROOT, it) }

// --- Sorting -----------------------------------------------------------------

fun sortSongs(songs: List<Song>, sort: SongSort, albums: List<Album>): List<Song> {
    if (sort == SongSort.DATE_ADDED) return songs.sortedByDescending { it.dateAdded }
    if (sort == SongSort.DURATION) return songs.sortedBy { it.durationMs }
    val collator = Collator.getInstance()
    val needArtist = sort == SongSort.ARTIST || sort == SongSort.YEAR
    val needAlbum = sort == SongSort.ALBUM
    val keyed = songs.map { song ->
        SongKeys(
            song = song,
            title = sortKey(collator, song.title),
            artist = if (needArtist) sortKey(collator, song.artistName) else null,
            album = if (needAlbum) sortKey(collator, song.albumTitle) else null,
        )
    }
    val byTitle = Comparator<SongKeys> { a, b -> keyComparator.compare(a.title, b.title) }
    val byArtist = Comparator<SongKeys> { a, b -> keyComparator.compare(a.artist, b.artist) }
    val sorted = when (sort) {
        SongSort.TITLE -> keyed.sortedWith(byTitle)
        SongSort.ARTIST -> keyed.sortedWith(byArtist.then(byTitle))
        SongSort.ALBUM -> keyed.sortedWith(
            Comparator<SongKeys> { a, b -> keyComparator.compare(a.album, b.album) }
                .then(compareBy<SongKeys> { it.song.discNumber })
                .then(compareBy<SongKeys, Int?>(nullsLast<Int>()) { it.song.trackNumber })
                .then(byTitle),
        )
        SongSort.YEAR -> {
            // The album's full release date is more precise (and keeps an album together) than a track's year tag.
            val albumKeys = albums.associate { it.id to it.releaseSortKey }
            fun key(song: Song): String? = song.albumId?.let(albumKeys::get) ?: yearKey(song.year)
            keyed.sortedWith(
                Comparator<SongKeys> { a, b -> releaseKeyComparator.compare(key(a.song), key(b.song)) }
                    .then(byArtist)
                    .then(byTitle),
            )
        }
        else -> keyed
    }
    return sorted.map { it.song }
}

fun sortAlbums(albums: List<Album>, sort: AlbumSort, artistNameOf: (Album) -> String?): List<Album> {
    if (sort == AlbumSort.RECENT) return albums.sortedByDescending { it.dateAdded }
    val collator = Collator.getInstance()
    val needArtist = sort == AlbumSort.ARTIST || sort == AlbumSort.YEAR
    val keyed = albums.map { album ->
        AlbumKeys(album, sortKey(collator, album.title), if (needArtist) sortKey(collator, artistNameOf(album)) else null)
    }
    val byTitle = Comparator<AlbumKeys> { a, b -> keyComparator.compare(a.title, b.title) }
    val byArtist = Comparator<AlbumKeys> { a, b -> keyComparator.compare(a.artist, b.artist) }
    val byRelease = Comparator<AlbumKeys> { a, b -> releaseKeyComparator.compare(a.album.releaseSortKey, b.album.releaseSortKey) }
    val sorted = when (sort) {
        AlbumSort.TITLE -> keyed.sortedWith(byTitle)
        AlbumSort.ARTIST -> keyed.sortedWith(byArtist.then(byRelease).then(byTitle))
        AlbumSort.YEAR -> keyed.sortedWith(byRelease.then(byArtist).then(byTitle))
        AlbumSort.FAVORITES -> keyed.sortedWith(compareByDescending<AlbumKeys> { it.album.isFavorite }.then(byTitle))
        else -> keyed
    }
    return sorted.map { it.album }
}

fun sortArtists(artists: List<Artist>, sort: ArtistSort, albums: List<Album>): List<Artist> {
    val collator = Collator.getInstance()
    val keyed = artists.map { ArtistKeys(it, sortKey(collator, it.name)) }
    val byName = Comparator<ArtistKeys> { a, b -> keyComparator.compare(a.name, b.name) }
    val sorted = when (sort) {
        ArtistSort.NAME -> keyed.sortedWith(byName)
        ArtistSort.FAVORITES -> keyed.sortedWith(compareByDescending<ArtistKeys> { it.artist.isFavorite }.then(byName))
        ArtistSort.YEAR -> {
            // An artist's "release year" is the date of their earliest album.
            val earliest: Map<Long, String?> = albums
                .filter { it.albumArtistId != null }
                .groupBy { it.albumArtistId!! }
                .mapValues { (_, list) -> list.mapNotNull { it.releaseSortKey }.minOrNull() }
            keyed.sortedWith(
                Comparator<ArtistKeys> { a, b -> releaseKeyComparator.compare(earliest[a.artist.id], earliest[b.artist.id]) }.then(byName),
            )
        }
    }
    return sorted.map { it.artist }
}

// --- Change detection ---------------------------------------------------------

/**
 * A fingerprint of every Song field that sorting, grouping, the genre filter or the A-Z index read. Two lists with the
 * same fingerprint sort, group and index identically, so the Library can skip that work when a list differs only in
 * things like favorite flags, play counts or last-played times (which change on every track start).
 */
fun librarySongsSignature(songs: List<Song>): Long {
    var h = songs.size.toLong()
    for (s in songs) {
        h = h * 31 + s.id
        h = h * 31 + s.title.hashCode()
        h = h * 31 + (s.artistName?.hashCode() ?: 0)
        h = h * 31 + (s.artistId ?: 0L)
        h = h * 31 + (s.albumTitle?.hashCode() ?: 0)
        h = h * 31 + (s.albumId ?: 0L)
        h = h * 31 + (s.genreName?.hashCode() ?: 0)
        h = h * 31 + (s.year ?: 0)
        h = h * 31 + (s.trackNumber ?: 0)
        h = h * 31 + s.discNumber
        h = h * 31 + s.dateAdded
        h = h * 31 + s.durationMs
    }
    return h
}

// --- Genres ------------------------------------------------------------------

/** Case/whitespace-insensitive identity of a genre, or null when the tag is missing/blank. */
fun genreKey(name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)

/** key -> the first spelling seen, used as the label in the genre menu. */
fun genreDisplayNames(songs: List<Song>): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for (song in songs) {
        val key = genreKey(song.genreName) ?: continue
        result.getOrPut(key) { song.genreName!!.trim() }
    }
    return result
}

fun songGenreSet(song: Song): Set<String> = setOfNotNull(genreKey(song.genreName))

/** albumId -> genre keys of the songs on that album. */
fun albumGenreMap(songs: List<Song>): Map<Long, Set<String>> {
    val result = HashMap<Long, MutableSet<String>>()
    for (song in songs) {
        val albumId = song.albumId ?: continue
        val key = genreKey(song.genreName) ?: continue
        result.getOrPut(albumId) { mutableSetOf() }.add(key)
    }
    return result
}

/** artistId -> genre keys of their songs, counting both the track artist and the album artist. */
fun artistGenreMap(songs: List<Song>, albums: List<Album>): Map<Long, Set<String>> {
    val albumArtist = albums.associate { it.id to it.albumArtistId }
    val result = HashMap<Long, MutableSet<String>>()
    for (song in songs) {
        val key = genreKey(song.genreName) ?: continue
        song.artistId?.let { result.getOrPut(it) { mutableSetOf() }.add(key) }
        song.albumId?.let { albumArtist[it] }?.let { result.getOrPut(it) { mutableSetOf() }.add(key) }
    }
    return result
}

/** What the genre menu offers for one category. */
data class GenreChoices(val names: List<String>, val hasUnknown: Boolean) {
    fun accepts(selected: String?): Boolean = when (selected) {
        null -> true
        UNKNOWN_GENRE -> hasUnknown
        else -> names.any { genreKey(it) == genreKey(selected) }
    }
}

fun genreChoices(itemGenres: Collection<Set<String>>, display: Map<String, String>): GenreChoices {
    val collator = Collator.getInstance()
    val keys = itemGenres.flatMapTo(LinkedHashSet()) { it }
    val names = keys.mapNotNull(display::get).sortedWith { a, b -> collator.compare(a, b) }
    return GenreChoices(names, hasUnknown = itemGenres.any { it.isEmpty() })
}

fun matchesGenre(itemGenres: Set<String>, selected: String?): Boolean = when (selected) {
    null -> true
    UNKNOWN_GENRE -> itemGenres.isEmpty()
    else -> genreKey(selected) in itemGenres
}

fun filterSongsByGenre(songs: List<Song>, selected: String?): List<Song> =
    if (selected == null) songs else songs.filter { matchesGenre(songGenreSet(it), selected) }

fun filterAlbumsByGenre(albums: List<Album>, genres: Map<Long, Set<String>>, selected: String?): List<Album> =
    if (selected == null) albums else albums.filter { matchesGenre(genres[it.id].orEmpty(), selected) }

fun filterArtistsByGenre(artists: List<Artist>, genres: Map<Long, Set<String>>, selected: String?): List<Artist> =
    if (selected == null) artists else artists.filter { matchesGenre(genres[it.id].orEmpty(), selected) }
