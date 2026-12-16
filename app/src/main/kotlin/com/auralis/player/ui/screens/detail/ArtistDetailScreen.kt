package com.auralis.player.ui.screens.detail

import com.auralis.player.ui.components.GlassToolbarButton

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import com.auralis.player.ui.components.AnimatedHeart
import com.auralis.player.ui.theme.appearOnEnter
import com.auralis.player.ui.theme.rememberEntranceTracker
import com.auralis.player.ui.theme.staggeredEntrance
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.auralis.player.R
import com.auralis.player.domain.util.releaseYear
import com.auralis.player.domain.model.Album
import com.auralis.player.domain.model.Song
import com.auralis.player.ui.components.AlbumGridTile
import com.auralis.player.ui.components.EmptyState
import com.auralis.player.ui.components.PlayAction
import com.auralis.player.ui.components.SectionHeading
import com.auralis.player.ui.screens.AlbumCard
import com.auralis.player.ui.screens.MenuSongRow
import com.auralis.player.ui.screens.PlaylistTarget
import com.auralis.player.ui.screens.PlaylistTargetDialog
import com.auralis.player.ui.screens.MusicScreensViewModel
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Artist page: the artist's name at the top, an "Albums" section directly beneath it
 * (oldest release first, undated albums last; sorting happens in the repository), then
 * the artist's songs. The list runs behind the floating mini player and glass bottom bar; [bottomInset]
 * (their height) is its end padding, so the last song can always be scrolled fully into view.
 */
@Composable
fun ArtistDetailScreen(onBack: () -> Unit, onOpenAlbum: (Long) -> Unit = {}, onOpenArtist: (Long) -> Unit = {}, bottomInset: Dp = 0.dp) {
    val model: MusicScreensViewModel = hiltViewModel()
    val artist by model.artist.collectAsState(initial = null)
    val albums by model.artistAlbums.collectAsState(initial = emptyList())
    val songs by model.artistSongs.collectAsState(initial = emptyList())
    // Derived only when the lists change (not on every recomposition). `albums` already comes from the
    // repository de-duplicated by album id and limited to albums that still have an available song, so
    // its size is the number of distinct albums and follows scans, additions and removals live.
    val songCount = remember(songs) { uniqueArtistSongCount(songs) }
    val albumCount = remember(albums) { uniqueArtistAlbumCount(albums) }
    var playlistTarget by remember { mutableStateOf<PlaylistTarget?>(null) }
    val entrance = rememberEntranceTracker()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Responsive: as many ~156 dp wide cards per row as fit, never fewer than two.
        val columns = (maxWidth / 156.dp).toInt().coerceAtLeast(2)
        val albumRows = remember(albums, columns) { albums.chunked(columns) }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset)) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassToolbarButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.detail_back))
                    }
                    Spacer(Modifier.weight(1f))
                    artist?.let { current ->
                        GlassToolbarButton(onClick = { model.favoriteArtist(current.id, current.isFavorite) }) {
                            AnimatedHeart(
                                isFavorite = current.isFavorite,
                                contentDescription = stringResource(if (current.isFavorite) R.string.details_unfavorite else R.string.details_favorite),
                                activeTint = LocalContentColor.current,
                                inactiveTint = LocalContentColor.current,
                            )
                        }
                    }
                }
                artist?.let { current ->
                    Text(
                        current.name,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().appearOnEnter().padding(horizontal = 16.dp),
                    )
                    Text(
                        stringResource(R.string.artist_song_count, songCount) + " • " +
                            pluralStringResource(R.plurals.artist_album_count, albumCount, albumCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.appearOnEnter(50).padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            if (artist != null && albums.isNotEmpty()) {
                item {
                    SectionHeading(stringResource(R.string.library_tab_albums), Modifier.padding(horizontal = 16.dp))
                }
                itemsIndexed(albumRows, key = { _, row -> "albums-${row.first().id}" }) { rowIndex, rowAlbums ->
                    Row(
                        Modifier
                            .staggeredEntrance(entrance, "albums-${rowAlbums.first().id}", rowIndex)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        rowAlbums.forEach { album ->
                            AlbumCard(
                                album,
                                artistName = artist?.name,
                                model = model,
                                onOpen = { onOpenAlbum(album.id) },
                                modifier = Modifier.weight(1f),
                                showYear = true,
                                onAddToPlaylist = { playlistTarget = it },
                                onOpenArtist = onOpenArtist,
                            )
                        }
                        repeat(columns - rowAlbums.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            if (songs.isEmpty()) {
                if (artist != null) item { EmptyState("No tracks found", "This artist has no available songs.") }
            } else {
                item {
                    SectionHeading("Songs", Modifier.padding(horizontal = 16.dp))
                    Row(
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PlayAction(onClick = { model.play(songs) })
                        PlayAction(onClick = { model.shuffle(songs) }, label = stringResource(R.string.action_shuffle))
                    }
                }
                itemsIndexed(songs, key = { _, song -> "song-${song.id}" }) { songIndex, song ->
                    MenuSongRow(
                        song,
                        model,
                        onPlay = { model.play(songs, songIndex) },
                        onAddToPlaylist = { playlistTarget = it },
                        onOpenArtist = onOpenArtist,
                        onOpenAlbum = onOpenAlbum,
                        modifier = Modifier.staggeredEntrance(entrance, "song-${song.id}", songIndex),
                    )
                }
            }
        }
    }
    PlaylistTargetDialog(playlistTarget, model) { playlistTarget = null }
}

internal fun uniqueArtistSongCount(songs: List<Song>): Int = songs.asSequence().map(Song::id).distinct().count()

/** Distinct albums of an artist: an album is counted once however many of its tracks the artist has. */
internal fun uniqueArtistAlbumCount(albums: List<Album>): Int = albums.asSequence().map(Album::id).distinct().count()
