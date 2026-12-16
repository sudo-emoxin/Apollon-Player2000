# Auralis Responsive Artwork Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Improve artwork clarity and responsive sizing throughout the app without distortion, expensive full-resolution decoding, or unwanted layout changes.

**Architecture:** Keep `ArtworkImage`'s bounded bitmap cache and IO decoding. Audit shared artwork call sites and ensure decode targets match rendered pixel bounds and density; keep square album covers square, artist artwork circular and intentional artwork fills cropped while other source images fit.

**Tech Stack:** Kotlin, Jetpack Compose Image/ContentScale, Android BitmapFactory, JUnit and emulator visual review.

**Spec:** `docs/superpowers/specs/2026-11-11-player-navigation-theme-artwork-design.md`

## Global Constraints

- Preserve artwork sources, storage, rounded corners and established card geometry.
- Never stretch artwork or decode full-resolution sources unnecessarily.
- Keep decode off the main thread and the process-wide cache bounded.
- Preserve accessibility and placeholders when artwork is absent or unreadable.

## Review Focus

- High-density phone: decode resolution must cover rendered bounds without blur.
- Small phone: grids and list thumbnails must keep appropriate proportions.
- Wide/tall source image: crop/fit behavior must be deliberate and never distort.
- Large Now Playing cover: request sufficient pixels and retain bounded memory use.
- Missing/deleted/unreadable artwork: show the existing placeholder without crash or repeated excessive decode.

---

### Task 1: Artwork sizing and rendering tests

**Files:**
- Create: `app/src/test/kotlin/com/auralis/player/ui/components/ArtworkSizingTest.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/components/ArtworkImage.kt`
- Modify: call sites in `app/src/main/kotlin/com/auralis/player/ui/components/AlbumGridTile.kt`, `MusicRows.kt`, `app/src/main/kotlin/com/auralis/player/ui/screens/home/HomeScreen.kt`, `detail/AlbumDetailScreen.kt`, `playlists/PlaylistAddSongs.kt`, `playlists/PlaylistArt.kt`, `player/PlayerScreens.kt`, `player/NowPlayingScreen.kt`, and `edit/EditFileScreen.kt` only where audit finds an incorrect target or scale.

**Interfaces:**
- Produces: `internal fun artworkDecodeTargetPx(widthPx: Int, heightPx: Int): Int`, selecting a decode target sufficient for the larger rendered dimension while retaining a practical upper bound aligned with the existing cache/memory policy.
- Existing `ArtworkImage` call sites continue passing measured or known layout dimensions; no external image-loading dependency is added.

- [ ] **Step 1:** Write failing tests for square, portrait, landscape, density-scaled bounds, and target cap behavior.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "com.auralis.player.ui.components.ArtworkSizingTest"`; confirm the target helper is missing.
- [ ] **Step 3:** Implement target-size helper and update only call sites where decode size differs materially from rendered size. Preserve each deliberate circle/crop/fit choice.
- [ ] **Step 4:** Rerun tests and review cache key, eviction bound and IO behavior for regressions.

### Task 2: Artwork visual verification

**Files:**
- No additional source files unless the emulator review finds a specific defect.

- [ ] **Step 1:** Run `:app:testDebugUnitTest` and `:app:assembleDebug`.
- [ ] **Step 2:** Inspect library grid, song rows, album and artist details, playlists, mini-player and full Now Playing on two emulator dimensions/densities where available.
- [ ] **Step 3:** Check square and wide/tall artwork, absent artwork, crop/fit, sharpness and transitions; state clearly if a second profile cannot be run.
