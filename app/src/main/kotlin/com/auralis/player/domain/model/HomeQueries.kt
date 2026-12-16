package com.auralis.player.domain.model

/** One album's listening signals, summed by the database over its available songs. */
data class AlbumSongStats(
    val albumId: Long,
    val favoriteSongs: Int,
    val playlistSongs: Int,
    val totalPlays: Int,
    val lastPlayedAt: Long,
)

/** Song counts and total durations (ms) of the three automatic playlists, from one aggregate query. */
data class CollectionCounts(
    val favorites: Int = 0,
    val recentlyPlayed: Int = 0,
    val mostPlayed: Int = 0,
    val favoritesMs: Long = 0L,
    val recentlyPlayedMs: Long = 0L,
    val mostPlayedMs: Long = 0L,
)

enum class CollectionKind { FAVORITES, RECENTLY_PLAYED, MOST_PLAYED }

/** Home's daily picks: [songs] holds only the rows currently shown, out of [totalSongs]. */
data class HomeDaily(val albums: List<Album>, val songs: List<Song>, val totalSongs: Int)
