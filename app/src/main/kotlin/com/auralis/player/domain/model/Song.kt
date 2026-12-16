package com.auralis.player.domain.model

import com.auralis.player.data.local.dao.LibrarySongRow
import com.auralis.player.data.local.dao.SongWithMetadata

/**
 * A song as the UI and player see it. Playback statistics (play count, last played) are deliberately not part of
 * it: they live on the stored `SongEntity` and are read by dedicated queries where they are needed, so no list
 * can carry a missing or made-up value.
 */
data class Song(
    val id: Long,
    val documentId: String,
    val folderId: Long,
    val title: String,
    val artistId: Long?,
    val artistName: String?,
    val albumId: Long?,
    val albumTitle: String?,
    val genreId: Long?,
    val composer: String?,
    val year: Int?,
    val trackNumber: Int?,
    val totalTracks: Int?,
    val discNumber: Int,
    val totalDiscs: Int?,
    val durationMs: Long,
    val isFavorite: Boolean,
    /** Absolute path of the album cover file, or null. */
    val artworkUri: String? = null,
    val dateAdded: Long = 0L,
    val genreName: String? = null,
    val mimeType: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val displayName: String? = null,
)

fun LibrarySongRow.toDomain(): Song = Song(
    id = id, documentId = documentId, folderId = folderId, title = title, artistId = artistId,
    artistName = artistName, albumId = albumId, albumTitle = albumTitle, genreId = genreId, composer = composer,
    year = year, trackNumber = trackNumber, totalTracks = totalTracks, discNumber = discNumber,
    totalDiscs = totalDiscs, durationMs = durationMs, isFavorite = isFavorite,
    artworkUri = artworkUri, dateAdded = dateAdded, genreName = genreName, mimeType = mimeType,
    bitrateKbps = bitrateKbps, sampleRateHz = sampleRateHz, displayName = displayName,
)

fun SongWithMetadata.toDomain(): Song = Song(
    id = song.id,
    documentId = song.documentId,
    folderId = song.folderId,
    title = song.title,
    artistId = song.artistId,
    artistName = artistName,
    albumId = song.albumId,
    albumTitle = albumTitle,
    genreId = song.genreId,
    composer = song.composer,
    year = song.year,
    trackNumber = song.trackNumber,
    totalTracks = song.totalTracks,
    discNumber = song.discNumber,
    totalDiscs = song.totalDiscs,
    durationMs = song.durationMs,
    isFavorite = song.isFavorite,
    artworkUri = artworkUri,
    dateAdded = song.dateAdded,
    genreName = genreName,
    mimeType = song.mimeType,
    bitrateKbps = song.bitrateKbps,
    sampleRateHz = song.sampleRateHz,
    displayName = song.displayName,
)
