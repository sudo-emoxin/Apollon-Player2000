# Player Navigation, Theme, and Artwork Improvements

## Goal

Implement the six enhancements supplied in the user's pasted request while preserving Auralis's current features, visual identity, and saved library/settings data.

## Current Architecture

- The app is a Kotlin/Jetpack Compose application using Navigation Compose in `AuralisNavGraph` and `NavController` for its single navigation stack. Bottom-bar sections use `openSection`, which saves/restores state and prevents a repeat tap on the active root from navigating.
- Shared `AlbumMenuButton` and `MenuSongRow` components define album/song actions. Detail pages and Now Playing already have navigation callbacks for some album/artist links.
- Artist detail observes live artist album/song flows through `MusicScreensViewModel`.
- `AuralisTheme` supplies the active Material color scheme. Settings paints its full root with `scheme.background`; Playlist detail should be checked for incomplete root/background coverage.
- `ArtworkImage` is the shared artwork component. It decodes files off the main thread, caches decoded images in a bounded process-wide LRU cache keyed by source and target pixels, and currently renders with `ContentScale.Crop`.

## Design

### 1. Predictable Back navigation

Continue using the existing `NavController`; do not introduce a second navigation-history store. Route all detail/player/queue/equalizer navigation initiated inside `AuralisNavGraph` and shared media menus through one internal navigation policy. If the exact destination (including its ID argument) is already current, treat the request as a no-op. If the exact destination is already earlier in the active stack, pop back to that entry instead of pushing a duplicate. Otherwise navigate with `launchSingleTop`. Keep bottom-bar section save/restore behavior and scroll-reset signaling intact. Both visible Back buttons and Android system Back continue to pop the same NavController stack, preserving each retained destination's Compose saved state.

The policy applies to albums, artists, playlists, smart collections, Settings, Queue, Equalizer, Search and Now Playing. It must not collapse distinct IDs or unrelated legitimate history. Android system Back remains delegated to Navigation Compose rather than adding a competing `BackHandler`.

### 2. Artist song count

Show a localized count label beside/below the artist name in the existing header. Derive the count from the currently observed artist song list, deduplicated by stable `Song.id`, so updates to the library flow update the label without an extra query. Display zero while the artist has no loaded songs, and keep layout sizing/overflow behavior appropriate for long artist names and RTL.

### 3. Shared media navigation actions

Add localized “Go to Artist” and “Go to Album” menu actions through the shared menu components. Album menus use the album's associated artist ID; for multi-artist album metadata, use the current album-to-artist association represented by the model and navigate only when it resolves to a valid artist. Song menus use the song's nullable artist and album IDs. Omit an action when its destination ID is missing. Callbacks use the shared navigation policy so invoking an action from Home, Search, Library, a playlist, or Now Playing behaves consistently.

### 4. Full-screen theme consistency

Keep the existing theme selector and accent behavior. Ensure Settings and playlist list/detail/collection roots paint the entire available screen from the active `MaterialTheme.colorScheme`, and remove only unintended fixed/default backgrounds that cover that root. Dialogs, menus, headers and list surfaces must use the active Material scheme or existing theme-aware glass components. Artwork-derived gradients and intentional image overlays are not theme backgrounds and remain intact. Theme changes should continue to flow through the existing settings collection and recomposition path.

### 5. Responsive, clear artwork

Retain `ArtworkImage`, its bounded LRU cache and background decoding. Audit each shared artwork call site and give it a target size that reflects its rendered bounds, including both dimensions for non-square surfaces. Keep square covers square, preserve deliberate circular artist images, use the existing crop only where the design calls for edge-to-edge artwork, and use fit behavior where the entire source image must remain visible. Decode at sufficient pixel density for the rendered bounds without decoding full originals into memory. Avoid changing card geometry or artwork styling beyond correcting inconsistent scaling, blurry decode sizes or distortion.

### 6. Localization and accessibility

Add English and Persian resources for new labels/actions. Preserve semantic descriptions for controls and verify right-to-left ordering, content descriptions, and readable count text.

## Verification and Acceptance

- Unit tests cover the shared navigation policy for a repeated current destination, an existing prior destination, distinct IDs and a new destination; artist count deduplication covers repeated references and changing lists.
- Run the complete `testDebugUnitTest` suite and `assembleDebug`.
- On an emulator, verify hardware/system Back and visible Back through nested artist/album, playlist, settings and playback destinations; invoke album/song actions from representative shared menus and missing-metadata cases.
- Check artist count updates after a library change, and check Settings and playlist list/detail under light, dark and accent/dynamic theme settings.
- Inspect artwork on at least two emulator/device dimensions or densities; check square, wide and tall image sources for correct sizing, crop/fit behavior and no crash. If a second device profile is unavailable, report that limitation instead of claiming it was verified.
- Review changed files for imports, duplicate navigation/menu logic, unintentional design changes and persistence/data integrity.

## Non-goals

- Replacing Navigation Compose or adding an independent navigation-history database.
- Redesigning the app or changing its established spacing, typography, artwork shape, or colors.
- Changing artwork storage, scanning, metadata identity, or audio playback behavior.
- Removing, renaming, or simplifying existing menu items or screens.
