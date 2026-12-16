package com.auralis.player.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.auralis.player.data.local.dao.AlbumDao
import com.auralis.player.data.local.dao.ArtistDao
import com.auralis.player.data.local.dao.DuplicateFingerprintDao
import com.auralis.player.data.local.dao.MusicFolderDao
import com.auralis.player.data.local.dao.PlaybackHistoryDao
import com.auralis.player.data.local.dao.PlaylistDao
import com.auralis.player.data.local.dao.SongDao
import com.auralis.player.data.local.entity.MusicFolderEntity
import com.auralis.player.data.local.entity.PlaylistEntity
import com.auralis.player.data.scanner.LibraryScanner
import com.auralis.player.data.scanner.LibraryScanWorker
import com.auralis.player.domain.model.Album
import com.auralis.player.domain.model.AlbumRecentPlays
import com.auralis.player.domain.model.Artist
import com.auralis.player.domain.model.LibraryStats
import com.auralis.player.domain.model.MusicFolder
import com.auralis.player.domain.model.Playlist
import com.auralis.player.domain.model.PlaylistEntry
import com.auralis.player.domain.model.ScanOutcome
import com.auralis.player.domain.model.ScanProgress
import com.auralis.player.domain.model.Song
import com.auralis.player.domain.model.toDomain
import com.auralis.player.domain.repository.MusicRepository
import com.auralis.player.domain.util.albumReleaseOrder
import com.auralis.player.domain.util.albumTrackOrder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import com.auralis.player.data.local.dao.CollectionSearchRow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.paging.map
import com.auralis.player.domain.model.CollectionKind
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

class MusicRepositoryImpl @Inject constructor(
    private val songDao: SongDao,
    private val musicFolderDao: MusicFolderDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val albumDao: AlbumDao,
    private val artistDao: ArtistDao,
    private val playlistDao: PlaylistDao,
    private val duplicateFingerprintDao: DuplicateFingerprintDao,
    private val libraryScanner: LibraryScanner,
    private val genreDao: com.auralis.player.data.local.dao.GenreDao,
    private val metadataEditService: com.auralis.player.data.tags.MetadataEditService,
    private val artworkStore: com.auralis.player.data.artwork.ArtworkStore,
    @ApplicationContext private val context: Context,
) : MusicRepository {

    override val scanProgress: StateFlow<ScanProgress> = libraryScanner.progress
    override val scanOutcome: StateFlow<ScanOutcome?> = libraryScanner.outcome

    // Every list flow below converts its database rows to domain models (and some sort them) with
    // flowOn(Dispatchers.Default): a collector from Compose runs on the main thread, so without it a
    // 10,000-song library was mapped and sorted on the UI thread each time the table changed.

    override fun observeRecentlyPlayedSongs(limit: Int): Flow<List<Song>> =
        songDao.observeRecentlyPlayed(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeRecentlyAddedSongs(limit: Int): Flow<List<Song>> =
        songDao.observeRecentlyAdded(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeFavoriteSongs(limit: Int): Flow<List<Song>> =
        songDao.observeFavorites(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeMostPlayedSongs(limit: Int): Flow<List<Song>> =
        songDao.observeMostPlayed(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override suspend fun setFavorite(songId: Long, isFavorite: Boolean) {
        songDao.setFavorite(songId, isFavorite, favoritedAt = if (isFavorite) System.currentTimeMillis() else null)
    }

    override suspend fun setAlbumFavorite(albumId: Long, isFavorite: Boolean) {
        albumDao.setFavorite(albumId, isFavorite)
    }

    override suspend fun setArtistFavorite(artistId: Long, isFavorite: Boolean) {
        artistDao.setFavorite(artistId, isFavorite)
    }

    override suspend fun addFolderAndScan(treeUri: String, displayName: String) {
        val folderId = musicFolderDao.insert(
            MusicFolderEntity(
                treeUri = treeUri,
                displayName = displayName,
                addedAt = System.currentTimeMillis(),
            ),
        )
        // insert() uses OnConflictStrategy.IGNORE (see MusicFolderDao) — if
        // the user re-picks a folder already saved, folderId comes back -1
        // and there is nothing new to scan.
        if (folderId <= 0) return

        val folder = MusicFolderEntity(
            id = folderId,
            treeUri = treeUri,
            displayName = displayName,
            addedAt = System.currentTimeMillis(),
        )
        LibraryScanWorker.enqueue(context, folder.id)
    }

    // Folder id -> its SAF tree URI. resolvePlayableUri() runs once per queued song, i.e. thousands of times
    // when a whole Library list is queued, and used to query the database for every single one of them.
    private val treeUriCache = ConcurrentHashMap<Long, Uri>()

    private suspend fun treeUriOf(folderId: Long): Uri? {
        treeUriCache[folderId]?.let { return it }
        val folder = musicFolderDao.findById(folderId) ?: return null
        return Uri.parse(folder.treeUri).also { treeUriCache[folderId] = it }
    }

    override suspend fun resolvePlayableUri(song: Song): Uri? {
        val treeUri = treeUriOf(song.folderId) ?: return null
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, song.documentId)
    }

    override suspend fun resolveParentFolderUri(song: Song): Uri? {
        val treeUri = treeUriOf(song.folderId) ?: return null
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentId = song.documentId.substringBeforeLast('/', rootId).ifBlank { rootId }
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
    }

    override suspend fun refreshSongMetadata(songId: Long): Boolean = libraryScanner.refreshSongMetadata(songId)

    override suspend fun getSongsByIds(ids: List<Long>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        // Chunked: SQLite limits bound parameters per statement.
        val byId = ids.distinct().chunked(500)
            .flatMap { chunk -> songDao.findWithMetadataByIds(chunk) }
            .associateBy { it.song.id }
        return ids.mapNotNull { id -> byId[id]?.toDomain() }
    }

    override suspend fun recordPlayed(songId: Long) {
        // Counters + history row in one transaction (one change notification instead of two).
        songDao.recordPlay(songId, playedAt = System.currentTimeMillis())
    }

    override fun observeAllSongs(): Flow<List<Song>> =
        songDao.observeAll().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeAlbums(): Flow<List<Album>> =
        albumDao.observeAll().distinctUntilChanged().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeRecentAlbums(limit: Int): Flow<List<Album>> =
        albumDao.observeRecent(limit).distinctUntilChanged().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observeAlbumRecentPlays(sinceMillis: Long): Flow<List<AlbumRecentPlays>> =
        playbackHistoryDao.observeAlbumRecentPlays(sinceMillis).map { rows ->
            rows.map { AlbumRecentPlays(albumId = it.albumId, plays = it.plays, days = it.days) }
        }

    override fun observeSavedSongIds(): Flow<List<Long>> = playlistDao.observeSavedSongIds()

    override fun observeLibrarySongs(): Flow<List<Song>> =
        songDao.observeLibrary()
            .distinctUntilChanged() // Before mapping: a play-count-only change stops here.
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.Default)

    override fun observeCollectionCounts() = songDao.observeCollectionCounts().distinctUntilChanged()

    /**
     * One page at a time from the database (Room's PagingSource), as lightweight rows. Room re-runs the query when
     * `songs` changes, so a play refreshes the visible window, but only pages around the viewport are ever loaded.
     * With a search text the matching ids are worked out in Kotlin (Unicode-aware, as before) and pages load by id.
     * The collection's text rows are read from the database ONCE while the page is collected, not once per keystroke;
     * each new search text only re-filters them in memory. They are released when collection stops.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun pagedCollection(kind: CollectionKind, queries: Flow<String>): Flow<androidx.paging.PagingData<Song>> {
        val config = androidx.paging.PagingConfig(pageSize = 40, prefetchDistance = 40, initialLoadSize = 80, enablePlaceholders = false)
        return kotlinx.coroutines.flow.channelFlow {
            // Started by the first non-blank search, so browsing without searching never reads the text rows.
            val rows = searchRows(kind).stateIn(this, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(2_000), null)
            queries.map { it.trim() }.distinctUntilChanged().flatMapLatest { query ->
                if (query.isEmpty()) {
                    androidx.paging.Pager(config) {
                        when (kind) {
                            CollectionKind.FAVORITES -> songDao.pagingFavorites()
                            CollectionKind.RECENTLY_PLAYED -> songDao.pagingRecentlyPlayed()
                            CollectionKind.MOST_PLAYED -> songDao.pagingMostPlayed()
                        }
                    }.flow.map { data -> data.map { it.toDomain() } }
                } else {
                    rows.filterNotNull()
                        .map { list -> list.filter { matchesSearch(it.title, it.artistName, it.albumTitle, query) }.map { it.id } }
                        .distinctUntilChanged() // a play re-reads the rows, but the matching ids are unchanged
                        .flatMapLatest { ids -> androidx.paging.Pager(config) { IdListPagingSource(ids, ::songsInOrder) }.flow }
                }
            }.collect { send(it) }
        }.flowOn(Dispatchers.Default)
    }

    /** The whole collection (or the searched part of it) in display order, for Play / Shuffle / queue actions. */
    override suspend fun collectionSongs(kind: CollectionKind, query: String): List<Song> {
        if (query.isBlank()) {
            val rows = when (kind) {
                CollectionKind.FAVORITES -> songDao.favoritesOnce()
                CollectionKind.RECENTLY_PLAYED -> songDao.recentlyPlayedOnce()
                CollectionKind.MOST_PLAYED -> songDao.mostPlayedOnce()
            }
            return withContext(Dispatchers.Default) { rows.map { it.toDomain() } }
        }
        val ids = matchingIds(kind, query).first()
        return ids.chunked(SONG_ID_CHUNK).flatMap { songsInOrder(it) }
    }

    private fun searchRows(kind: CollectionKind): Flow<List<CollectionSearchRow>> = when (kind) {
        CollectionKind.FAVORITES -> songDao.observeFavoriteSearchRows()
        CollectionKind.RECENTLY_PLAYED -> songDao.observeRecentSearchRows()
        CollectionKind.MOST_PLAYED -> songDao.observeMostSearchRows()
    }.distinctUntilChanged()

    private fun matchingIds(kind: CollectionKind, query: String): Flow<List<Long>> = searchRows(kind)
        .map { rows -> rows.filter { matchesSearch(it.title, it.artistName, it.albumTitle, query) }.map { it.id } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    /** Rows for [ids] (at most [SONG_ID_CHUNK]), in the order of [ids]; hidden or deleted songs drop out. */
    private suspend fun songsInOrder(ids: List<Long>): List<Song> {
        val byId = songDao.rowsByIds(ids).associateBy { it.id }
        return ids.mapNotNull { byId[it]?.toDomain() }
    }

    private class IdListPagingSource(
        private val ids: List<Long>,
        private val load: suspend (List<Long>) -> List<Song>,
    ) : androidx.paging.PagingSource<Int, Song>() {
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Song> = try {
            val page = idPage(ids, params.key, params.loadSize)
            LoadResult.Page(load(page.ids), page.prevKey, page.nextKey)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            LoadResult.Error(e)
        }

        override fun getRefreshKey(state: androidx.paging.PagingState<Int, Song>): Int? =
            state.anchorPosition?.let { (it - state.config.initialLoadSize / 2).coerceAtLeast(0) }
    }

    override fun observeAlbumSongStats() = songDao.observeAlbumSongStats().distinctUntilChanged()

    override fun observeAvailableSongIds(): Flow<List<Long>> = songDao.observeAvailableIds().distinctUntilChanged()

    override fun observeSongsByIds(ids: List<Long>): Flow<List<Song>> {
        if (ids.isEmpty()) return kotlinx.coroutines.flow.flowOf(emptyList())
        // Chunked for SQLite's bound-parameter limit. The caller restores the order.
        return combine(ids.chunked(500).map { songDao.observeByIds(it) }) { parts ->
            parts.flatMap { rows -> rows.map { it.toDomain() } }
        }.flowOn(Dispatchers.Default)
    }

    override fun observeLibraryStats(): Flow<LibraryStats> = combine(
        songDao.observeTotals(),
        albumDao.observeCount(),
        artistDao.observeCount(),
        playlistDao.observeCount(),
    ) { totals, albums, artists, playlists ->
        LibraryStats(
            songCount = totals.count,
            albumCount = albums,
            artistCount = artists,
            playlistCount = playlists,
            totalSizeBytes = totals.sizeBytes,
            totalDurationMs = totals.durationMs,
        )
    }

    // The artist queries read `songs` (an artist is listed only if it has available songs), so a play re-runs them.
    // Equal results are dropped before they are mapped.
    override fun observeArtists(): Flow<List<Artist>> =
        artistDao.observeAll().distinctUntilChanged().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    // The main Search. Matching is Kotlin's Unicode-aware contains (the same as the collection search); the text rows
    // are read once per visit, and only the few matching ids are observed as full results (so hearts etc. stay live).
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun searchSongs(queries: Flow<String>): Flow<List<Song>> =
        liveMatches(queries, songDao.observeSearchRows(), SEARCH_SONG_LIMIT) { r, q ->
            matchesAnyText(q, r.title, r.artistName, r.albumTitle, r.composer, r.genreName)
        }.map { rows -> rows.map { it.id } }.distinctUntilChanged().flatMapLatest { ids ->
            if (ids.isEmpty()) {
                kotlinx.coroutines.flow.flowOf(emptyList())
            } else {
                songDao.observeRowsByIds(ids).distinctUntilChanged().map { rows ->
                    val byId = rows.associateBy { it.id }
                    ids.mapNotNull { byId[it]?.toDomain() }
                }
            }
        }.flowOn(Dispatchers.Default)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun searchAlbums(queries: Flow<String>): Flow<List<Album>> =
        liveMatches(queries, albumDao.observeSearchRows(), SEARCH_ALBUM_LIMIT) { r, q ->
            matchesAnyText(q, r.title, r.artistName)
        }.map { rows -> rows.map { it.id } }.distinctUntilChanged().flatMapLatest { ids ->
            if (ids.isEmpty()) {
                kotlinx.coroutines.flow.flowOf(emptyList())
            } else {
                albumDao.observeByIds(ids).distinctUntilChanged().map { rows ->
                    val byId = rows.associateBy { it.id }
                    ids.mapNotNull { byId[it]?.toDomain() }
                }
            }
        }.flowOn(Dispatchers.Default)

    // Artists are already listed (album artists, in sort order) by observeAll, so that list is filtered directly.
    override fun searchArtists(queries: Flow<String>): Flow<List<Artist>> =
        liveMatches(queries, artistDao.observeAll(), SEARCH_ARTIST_LIMIT) { a, q -> matchesAnyText(q, a.name) }
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.Default)

    override fun observeIsFavorite(songId: Long): Flow<Boolean> = songDao.observeIsFavorite(songId)

    override fun observeLyrics(songId: Long): Flow<String?> = songDao.observeLyrics(songId)

    override suspend fun setLyrics(songId: Long, lyrics: String?) {
        songDao.setLyrics(songId, lyrics?.take(MAX_LYRICS_LENGTH)?.takeIf(String::isNotBlank))
    }

    override fun observeAlbum(albumId: Long): Flow<Album?> =
        albumDao.observeById(albumId).distinctUntilChanged().map { it?.toDomain() }

    // Sorted in Kotlin by albumTrackOrder (disc, then track, missing track
    // numbers last) rather than in SQL, where NULLs would sort first.
    // Equal rows (a play changed only statistics, which these rows do not carry) stop before the map and sort.
    override fun observeAlbumSongs(albumId: Long): Flow<List<Song>> =
        songDao.observeAlbumRows(albumId).distinctUntilChanged().map { list ->
            list.map { it.toDomain() }.sortedWith(albumTrackOrder)
        }.flowOn(Dispatchers.Default)

    override fun observeArtist(artistId: Long): Flow<Artist?> =
        artistDao.observeById(artistId).distinctUntilChanged().map { it?.toDomain() }

    override fun observeArtistAlbums(artistId: Long): Flow<List<Album>> =
        albumDao.observeByAlbumArtist(artistId).distinctUntilChanged().map { list ->
            list.map { it.toDomain() }.distinctBy { it.id }.sortedWith(albumReleaseOrder)
        }.flowOn(Dispatchers.Default)

    override suspend fun findAlbumArtistId(albumId: Long): Long? = albumDao.findById(albumId)?.albumArtistId

    override fun observeArtistSongs(artistId: Long): Flow<List<Song>> =
        songDao.observeArtistRows(artistId).distinctUntilChanged().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override fun observePlaylists(): Flow<List<Playlist>> =
        playlistDao.observeAllWithCounts().map { list -> list.map { it.toDomain() } }

    override fun observePlaylist(playlistId: Long): Flow<Playlist?> =
        playlistDao.observeWithCountById(playlistId).map { it?.toDomain() }

    override fun observePlaylistEntries(playlistId: Long): Flow<List<PlaylistEntry>> =
        playlistDao.observeEntries(playlistId).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    override suspend fun createPlaylist(name: String): Long {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return -1L
        val now = System.currentTimeMillis()
        return playlistDao.insert(PlaylistEntity(name = trimmed, createdAt = now, updatedAt = now))
    }

    override suspend fun renamePlaylist(playlistId: Long, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        playlistDao.rename(playlistId, trimmed, System.currentTimeMillis())
    }

    override suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.delete(playlistId)
    }

    override suspend fun addSongToPlaylist(playlistId: Long, songId: Long) {
        playlistDao.appendSong(playlistId, songId, System.currentTimeMillis())
    }

    override suspend fun addSongsToPlaylist(playlistId: Long, songIds: List<Long>) {
        if (songIds.isEmpty()) return
        playlistDao.appendSongs(playlistId, songIds, System.currentTimeMillis())
    }

    override suspend fun addSongsToPlaylistSkippingDuplicates(playlistId: Long, songIds: List<Long>): Int =
        playlistDao.appendSongsSkippingDuplicates(playlistId, songIds, System.currentTimeMillis())

    override suspend fun favoriteSongs(songIds: List<Long>): Int =
        songDao.favoriteMissing(songIds, System.currentTimeMillis())

    override suspend fun removePlaylistEntry(entryId: Long) {
        playlistDao.removeEntry(entryId, System.currentTimeMillis())
    }

    override suspend fun reorderPlaylist(playlistId: Long, orderedEntryIds: List<Long>) {
        playlistDao.reorder(playlistId, orderedEntryIds)
    }

    override fun observeFolders(): Flow<List<MusicFolder>> =
        musicFolderDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun setFolderEnabled(folderId: Long, isEnabled: Boolean) {
        musicFolderDao.setEnabled(folderId, isEnabled)
    }

    override suspend fun removeFolder(folderId: Long) {
        // Cascades: removing a folder also removes every song row that
        // points at it (see the CASCADE foreign key on SongEntity.folderId),
        // and from there, its playlist entries and play history too.
        val folder = musicFolderDao.findById(folderId)
        // The folder-id -> tree-URI lookup is cached (see treeUriOf); change or remove a folder and the entry goes.
        treeUriCache.remove(folderId)
        musicFolderDao.delete(folderId)
        duplicateFingerprintDao.deleteForFolder(folderId)
        // Give the persisted SAF grant back; the system caps how many an app may hold.
        if (folder != null) {
            try {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(folder.treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (e: Exception) {
                // Already released or never held — nothing to do.
            }
        }
    }

    override suspend fun rescanFolder(folderId: Long) {
        val folder = musicFolderDao.findById(folderId) ?: return
        LibraryScanWorker.enqueue(context, folder.id, replace = true)
    }

    override suspend fun refreshLibrary(): Boolean {
        if (musicFolderDao.getEnabled().isEmpty()) return false
        LibraryScanWorker.enqueueAll(context)
        return true
    }

    override fun cancelRefresh() {
        LibraryScanWorker.cancelAll(context)
    }

    override suspend fun renewFolderAccess(folderId: Long, treeUri: String, displayName: String) {
        val previous = musicFolderDao.findById(folderId) ?: return
        treeUriCache.remove(folderId)
        musicFolderDao.updateTreeAccess(folderId, treeUri, displayName)
        if (previous.treeUri != treeUri) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(previous.treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        musicFolderDao.findById(folderId)?.let { LibraryScanWorker.enqueue(context, it.id, replace = true) }
    }

    override fun cancelFolderScan(folderId: Long) {
        LibraryScanWorker.cancel(context, folderId)
    }

    override suspend fun readSongTags(songId: Long) = metadataEditService.readTags(songId)

    override suspend fun applyMetadataEdits(request: com.auralis.player.domain.model.MetadataEditRequest) =
        metadataEditService.apply(request)

    override fun observeGenreNames(): Flow<List<String>> =
        genreDao.observeAll().map { list -> list.map { it.name } }

    override suspend fun setPlaylistArtwork(playlistId: Long, jpeg: ByteArray?): Boolean {
        if (jpeg == null) {
            playlistDao.setCustomArtwork(playlistId, null)
            return true
        }
        val path = artworkStore.save(jpeg) ?: return false
        playlistDao.setCustomArtwork(playlistId, path)
        return true
    }
}

private const val MAX_LYRICS_LENGTH = 100_000
