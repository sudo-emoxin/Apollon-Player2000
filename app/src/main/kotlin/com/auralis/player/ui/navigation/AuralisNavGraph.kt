package com.auralis.player.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.auralis.player.ui.screens.detail.AlbumDetailScreen
import com.auralis.player.ui.screens.detail.AlbumDetailViewModel
import com.auralis.player.ui.screens.detail.ArtistDetailScreen
import com.auralis.player.ui.screens.detail.ArtistDetailViewModel
import com.auralis.player.ui.screens.equalizer.EqualizerScreen
import com.auralis.player.ui.screens.home.HomeScreen
import com.auralis.player.ui.screens.library.LibraryScreen
import com.auralis.player.ui.screens.player.MiniPlayer
import com.auralis.player.ui.screens.player.NowPlayingScreen
import com.auralis.player.ui.screens.player.QueueScreen
import com.auralis.player.ui.screens.playlists.CollectionDetailScreen
import com.auralis.player.ui.screens.playlists.PlaylistDetailScreen
import com.auralis.player.ui.screens.playlists.PlaylistDetailViewModel
import com.auralis.player.ui.screens.playlists.PlaylistsScreen
import com.auralis.player.ui.screens.playlists.SmartCollection
import com.auralis.player.ui.screens.search.SearchScreen
import com.auralis.player.ui.screens.settings.SettingsScreen
import androidx.hilt.navigation.compose.hiltViewModel
import com.auralis.player.ui.components.EditFileActions
import com.auralis.player.ui.components.LocalEditFileActions
import com.auralis.player.ui.screens.edit.EditFileHost
import com.auralis.player.ui.screens.edit.EditFileViewModel
import com.auralis.player.ui.theme.Motion

private const val NOW_PLAYING_ROUTE = "now_playing"
private const val PLAYLIST_DETAIL_ROUTE = "playlist"
private const val COLLECTION_DETAIL_ROUTE = "collection"
private const val EQUALIZER_ROUTE = "equalizer"
private const val QUEUE_ROUTE = "queue"
private const val ALBUM_DETAIL_ROUTE = "album"
private const val ARTIST_DETAIL_ROUTE = "artist"

// --- Screen transitions ---------------------------------------------------------------------
// Three kinds of destination, each with its own, consistent motion (purely visual: the navigation
// logic itself is untouched):
//  * Now Playing slides up over whatever is underneath and slides back down; Queue and Equalizer do the
//    same with a shorter travel.
//  * Bottom-bar sections cross-fade with a tiny scale, so switching tabs feels like swapping, not moving.
//  * Detail pages (album, artist, playlist...) drift in from the side and back out the same way.

private val SectionRoutes = Destination.bottomBarItems.map { it.route }.toSet()
private val SheetRoutes = setOf(QUEUE_ROUTE, EQUALIZER_ROUTE)

private fun String?.isSection() = this != null && this in SectionRoutes
private fun String?.isSheet() = this != null && this in SheetRoutes
private fun String?.isModal() = this == NOW_PLAYING_ROUTE || isSheet()

private const val SectionFadeInDelay = 90
private const val SectionFadeInDuration = 210
private const val SectionFadeOutDuration = 90

private fun sectionEnter(): EnterTransition =
    fadeIn(tween(SectionFadeInDuration, SectionFadeInDelay, Motion.Enter)) +
        scaleIn(tween(SectionFadeInDuration, SectionFadeInDelay, Motion.Enter), initialScale = 0.98f)

private fun sectionExit(): ExitTransition = fadeOut(tween(SectionFadeOutDuration, easing = Motion.Exit))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.screenEnter(): EnterTransition {
    val to = targetState.destination.route
    return when {
        to == NOW_PLAYING_ROUTE -> slideInVertically(tween(Motion.Long, easing = Motion.Enter)) { it }
        to.isSheet() -> slideInVertically(tween(Motion.Long, easing = Motion.Enter)) { it / 5 } +
            fadeIn(tween(Motion.Medium, easing = Motion.Enter))
        to.isSection() -> sectionEnter()
        else -> slideInHorizontally(tween(Motion.Long, easing = Motion.Enter)) { it / 10 } +
            fadeIn(tween(Motion.Medium, easing = Motion.Enter))
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.screenExit(): ExitTransition {
    val to = targetState.destination.route
    return when {
        // The screen underneath a sliding sheet stays where it is.
        to.isModal() -> ExitTransition.None
        to.isSection() -> sectionExit()
        else -> slideOutHorizontally(tween(Motion.Long, easing = Motion.Standard)) { -it / 12 } +
            fadeOut(tween(Motion.Short, easing = Motion.Exit))
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.screenPopEnter(): EnterTransition {
    val from = initialState.destination.route
    val to = targetState.destination.route
    return when {
        // It never moved when the sheet opened, so there is nothing to bring back.
        from.isModal() -> EnterTransition.None
        from.isSection() && to.isSection() -> sectionEnter()
        else -> slideInHorizontally(tween(Motion.Long, easing = Motion.Enter)) { -it / 12 } +
            fadeIn(tween(Motion.Medium, easing = Motion.Enter))
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.screenPopExit(): ExitTransition {
    val from = initialState.destination.route
    return when {
        from == NOW_PLAYING_ROUTE -> slideOutVertically(tween(Motion.Long, easing = Motion.Exit)) { it }
        from.isSheet() -> slideOutVertically(tween(Motion.Medium, easing = Motion.Exit)) { it / 5 } +
            fadeOut(tween(Motion.Short, easing = Motion.Exit))
        from.isSection() -> sectionExit()
        else -> slideOutHorizontally(tween(Motion.Medium, easing = Motion.Exit)) { it / 8 } +
            fadeOut(tween(Motion.Short, easing = Motion.Exit))
    }
}

@Composable
fun AuralisNavGraph() {
    val navController = rememberNavController()
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val scrollResets = remember { ScrollResetSignals() }
    // One editor for the whole app: any song or album menu opens it through LocalEditFileActions.
    val editFile: EditFileViewModel = hiltViewModel()
    val editActions = remember(editFile) { EditFileActions(editSong = editFile::openSong, editAlbum = editFile::openAlbum) }

    CompositionLocalProvider(LocalScrollResetSignals provides scrollResets, LocalEditFileActions provides editActions) {
    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            // The mini player + bottom tabs hide on the full Now Playing screen, which has its own back
            // affordance instead. They slide away and back with the screen transition rather than popping.
            AnimatedVisibility(
                visible = currentRoute != NOW_PLAYING_ROUTE,
                enter = slideInVertically(tween(Motion.Long, easing = Motion.Enter)) { it } + fadeIn(tween(Motion.Medium)),
                exit = slideOutVertically(tween(Motion.Medium, easing = Motion.Exit)) { it } + fadeOut(tween(Motion.Short)),
            ) {
                Column {
                    MiniPlayer(onOpenNowPlaying = { navController.navigateSmart(NOW_PLAYING_ROUTE) })
                    AppBottomBar(navController)
                }
            }
        },
    ) { innerPadding ->
        // One scrolling architecture for every screen (the Album page is the reference): the NavHost never
        // reserves room for the floating mini player + glass bottom bar. Each screen is laid out to the bottom
        // edge, so its scrolling content runs behind the glass, and gives its own scrolling list `bottomInset`
        // of end padding, so the last item can always be scrolled clear of the panels.
        val bottomInset = innerPadding.calculateBottomPadding()
        val layoutDirection = LocalLayoutDirection.current
        // Screens that do not inset themselves keep only the status-bar (top) and side insets, never the bottom one.
        val topAndSides = PaddingValues.Absolute(
            left = innerPadding.calculateLeftPadding(layoutDirection),
            top = innerPadding.calculateTopPadding(),
            right = innerPadding.calculateRightPadding(layoutDirection),
        )
        NavHost(
            navController = navController,
            startDestination = Destination.Home.route,
            // These screens use edge-to-edge backdrops and inset their scrollable content
            // themselves, so the backdrop can continue behind system and floating bars.
            modifier = when {
                currentRoute == NOW_PLAYING_ROUTE -> Modifier
                currentRoute?.startsWith("$ALBUM_DETAIL_ROUTE/") == true -> Modifier
                currentRoute?.startsWith("$PLAYLIST_DETAIL_ROUTE/") == true -> Modifier
                currentRoute?.startsWith("$COLLECTION_DETAIL_ROUTE/") == true -> Modifier
                currentRoute == Destination.Playlists.route -> Modifier
                currentRoute == Destination.Settings.route -> Modifier
                else -> Modifier.padding(topAndSides)
            },
            enterTransition = { screenEnter() },
            exitTransition = { screenExit() },
            popEnterTransition = { screenPopEnter() },
            popExitTransition = { screenPopExit() },
        ) {
            composable(Destination.Home.route) {
                HomeScreen(
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    onOpenSearch = { navController.openSection(Destination.Search) },
                    bottomInset = bottomInset,
                )
            }
            composable(Destination.Library.route) {
                LibraryScreen(
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    bottomInset = bottomInset,
                )
            }
            composable(
                route = "$ALBUM_DETAIL_ROUTE/{${AlbumDetailViewModel.ALBUM_ID_ARG}}",
                arguments = listOf(navArgument(AlbumDetailViewModel.ALBUM_ID_ARG) { type = NavType.LongType }),
            ) {
                AlbumDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    bottomInset = innerPadding.calculateBottomPadding(),
                )
            }
            composable(
                route = "$ARTIST_DETAIL_ROUTE/{${ArtistDetailViewModel.ARTIST_ID_ARG}}",
                arguments = listOf(navArgument(ArtistDetailViewModel.ARTIST_ID_ARG) { type = NavType.LongType }),
            ) {
                ArtistDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    bottomInset = bottomInset,
                )
            }
            composable(Destination.Search.route) {
                SearchScreen(
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    bottomInset = bottomInset,
                )
            }
            composable(Destination.Playlists.route) {
                PlaylistsScreen(
                    onOpenPlaylist = { id -> navController.navigateSmart("$PLAYLIST_DETAIL_ROUTE/$id") },
                    onOpenCollection = { collection -> navController.navigateSmart("$COLLECTION_DETAIL_ROUTE/${collection.key}") },
                    bottomInset = innerPadding.calculateBottomPadding(),
                )
            }
            composable(
                route = "$COLLECTION_DETAIL_ROUTE/{${SmartCollection.KIND_ARG}}",
                arguments = listOf(navArgument(SmartCollection.KIND_ARG) { type = NavType.StringType }),
            ) { entry ->
                val collection = SmartCollection.fromKey(entry.arguments?.getString(SmartCollection.KIND_ARG))
                if (collection != null) CollectionDetailScreen(
                    collection,
                    onBack = { navController.popBackStack() },
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    bottomInset = innerPadding.calculateBottomPadding(),
                )
            }
            composable(
                route = "$PLAYLIST_DETAIL_ROUTE/{${PlaylistDetailViewModel.PLAYLIST_ID_ARG}}",
                arguments = listOf(
                    navArgument(PlaylistDetailViewModel.PLAYLIST_ID_ARG) { type = NavType.LongType },
                ),
            ) {
                PlaylistDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    bottomInset = innerPadding.calculateBottomPadding(),
                )
            }
            composable(Destination.Settings.route) {
                SettingsScreen(
                    onOpenEqualizer = { navController.navigateSmart(EQUALIZER_ROUTE) },
                    bottomInset = innerPadding.calculateBottomPadding(),
                )
            }
            composable(EQUALIZER_ROUTE) {
                EqualizerScreen(onBack = { navController.popBackStack() }, bottomInset = bottomInset)
            }
            composable(NOW_PLAYING_ROUTE) {
                NowPlayingScreen(
                    onBack = { navController.popBackStack() },
                    onOpenQueue = { navController.navigateSmart(QUEUE_ROUTE) },
                    onOpenEqualizer = { navController.navigateSmart(EQUALIZER_ROUTE) },
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                )
            }
            composable(QUEUE_ROUTE) {
                QueueScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAlbum = { id -> navController.navigateSmart("$ALBUM_DETAIL_ROUTE/$id") },
                    onOpenArtist = { id -> navController.navigateSmart("$ARTIST_DETAIL_ROUTE/$id") },
                    bottomInset = bottomInset,
                )
            }
        }
    }
    EditFileHost(editFile)
    }
}
