# Auralis Navigation and Media Actions Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make detail navigation predictable and expose consistent artist/album actions and live artist song counts.

**Architecture:** Keep Navigation Compose and the existing shared media menus. Add a small navigation policy that reuses an exact matching detail destination already on the stack, otherwise opens it once; route the existing menu callbacks through that policy. Derive artist count from the screen's observed songs.

**Tech Stack:** Kotlin, Jetpack Compose, Navigation Compose 2.10.2, Hilt, JUnit.

**Spec:** `docs/superpowers/specs/2026-11-11-player-navigation-theme-artwork-design.md`

## Global Constraints

- Preserve all current screens, media actions, section state restoration and scroll reset behavior.
- Do not add a second persistent navigation history or replace Navigation Compose.
- Keep library/settings data intact; no Room schema changes are required.
- New user-visible strings must be localized in English and Persian.

## Review Focus

- Repeated navigation to the same album/artist/playlist: the current screen stays put; verify via navigation-policy test.
- A different ID for the same detail route: it remains a distinct destination; verify via navigation-policy test.
- Target exists earlier in stack: return to that entry; verify via navigation-policy test.
- Song without artist/album IDs: omit corresponding menu rows; verify menu item builder test.
- Artist song list contains repeated IDs or updates: count unique IDs and recompute; verify count tests.

---

### Task 1: Navigation history policy

**Files:**
- Create: `app/src/main/kotlin/com/auralis/player/ui/navigation/NavigationPolicy.kt`
- Create: `app/src/test/kotlin/com/auralis/player/ui/navigation/NavigationPolicyTest.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/navigation/AuralisNavGraph.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/navigation/AppBottomBar.kt` only if a shared helper is needed; preserve `openSection` behavior.

**Interfaces:**
- Produces: an internal `NavigationAction` and pure `decideNavigation(current: String, target: String, targetInBackStack: Boolean): NavigationAction` used by the NavController adapter.
- The NavController adapter checks the exact route including arguments, does nothing for the exact current target, pops to an existing exact target, and otherwise navigates with `launchSingleTop = true`.

- [ ] **Step 1: Write failing tests** for current exact target (NoOp), target found earlier (PopToTarget), new target (Navigate), and same route with a different ID (Navigate).
- [ ] **Step 2: Run** `.\gradlew.bat :app:testDebugUnitTest --tests "com.auralis.player.ui.navigation.NavigationPolicyTest" --console=plain`; confirm the expected missing-policy failure.
- [ ] **Step 3: Implement** the pure policy and `NavHostController` adapter. Route detail, player, queue and equalizer navigations in `AuralisNavGraph` through it. Keep `Destination` root section changes on `openSection`.
- [ ] **Step 4: Rerun** the focused test and confirm all four behaviors pass.

### Task 2: Artist count and shared navigation menu entries

**Files:**
- Create: `app/src/test/kotlin/com/auralis/player/ui/screens/detail/ArtistSongCountTest.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/detail/ArtistDetailScreen.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/MediaMenus.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/ScreenViewModels.kt` only if menu actions require existing model navigation data.
- Modify: `app/src/main/kotlin/com/auralis/player/ui/navigation/AuralisNavGraph.kt`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/values-fa/strings.xml`
- Modify: `app/src/test/kotlin/com/auralis/player/ui/screens/...` for pure menu/count policy tests as needed.

**Interfaces:**
- Produces: `internal fun uniqueArtistSongCount(songs: List<Song>): Int = songs.map(Song::id).toSet().size`.
- `AlbumMenuButton` receives `onOpenArtist: (Long) -> Unit`.
- `MenuSongRow` receives optional `onOpenArtist: (Long) -> Unit` and `onOpenAlbum: (Long) -> Unit`; absent IDs produce no menu item.

- [ ] **Step 1: Write failing tests** for duplicate song IDs, empty and changing artist lists, and nullable album/artist IDs controlling menu availability.
- [ ] **Step 2: Run** the focused unit tests and confirm they fail because the count/menu policy does not exist.
- [ ] **Step 3: Implement** the count beside/below the artist title, extend shared menu APIs and wire navigation callbacks from all callers (Home, Search, Library, playlists, album/artist detail and Now Playing where rows are used). Use localized labels.
- [ ] **Step 4: Run** focused tests and inspect all call sites for missing callbacks or redundant menu items.

### Task 3: Navigation regression verification

**Files:**
- Modify: `app/src/test/kotlin/com/auralis/player/ui/navigation/NavigationPolicyTest.kt` if edge cases are discovered.

- [ ] **Step 1:** Run the full `:app:testDebugUnitTest` suite.
- [ ] **Step 2:** Build with `:app:assembleDebug`.
- [ ] **Step 3:** On emulator, open nested album/artist and playlist/detail paths, activate Go to Artist/Album from song and album menus, and verify visible Back and system Back return to the same prior screen without loops. Check missing metadata and a different ID of the same route.
