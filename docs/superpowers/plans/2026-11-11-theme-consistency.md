# Auralis Theme Consistency Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ensure Settings and playlist screens use the active application theme across the full screen and all overlays.

**Architecture:** Retain `AuralisTheme`, Material color-scheme state, existing theme selector and playlist artwork backdrop. Audit Settings and playlist list/detail/collection roots and replace only unintended fixed/default surfaces with theme-scheme surfaces or existing theme-aware glass components.

**Tech Stack:** Kotlin, Jetpack Compose Material 3, Compose UI tests where existing setup allows.

**Spec:** `docs/superpowers/specs/2026-11-11-player-navigation-theme-artwork-design.md`

## Global Constraints

- Preserve theme mode, accent color, dynamic color and immediate settings-flow recomposition.
- Preserve intentional cover-derived playlist gradients and artwork overlays.
- Do not introduce hardcoded colors that mask the active theme.
- Preserve current layouts, spacing and typography.

## Review Focus

- Light theme with custom accent: verify entire Settings and playlist screen follow active colors.
- Dark theme with custom accent: verify foreground contrast and glass controls.
- Dynamic color enabled on supported Android: verify screens use the dynamic scheme.
- Dialogs, menus and empty states: verify no system-default background bleeds through.
- Playlist backdrop with and without cover artwork: retain intentional artwork tint while respecting current theme luminance.

---

### Task 1: Testable theme surface policy

**Files:**
- Create: `app/src/test/kotlin/com/auralis/player/ui/theme/ScreenSurfaceTest.kt` (or a pure helper test if Compose UI test dependencies are unavailable)
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/settings/SettingsScreen.kt` only for confirmed theme inconsistencies.
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/playlists/PlaylistsScreen.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/playlists/PlaylistDetailScreen.kt`
- Modify: `app/src/main/kotlin/com/auralis/player/ui/screens/playlists/CollectionDetailScreen.kt`
- Modify: shared dialogs/menu components only where they introduce a default-colored surface.

**Interfaces:**
- Consumes: `MaterialTheme.colorScheme` and existing theme-aware glass components.
- Produces: a consistent root-surface policy for the named screens with no persistence/API changes.

- [ ] **Step 1:** Identify existing Compose test dependencies and write a failing screen/root surface test or a pure color-surface policy test that asserts the chosen surface follows the active scheme.
- [ ] **Step 2:** Run the focused test and confirm it fails for a fixed/default surface.
- [ ] **Step 3:** Implement only verified root or overlay fixes; keep `SettingsScreen`'s existing themed background and `PlaylistBackdrop` cover gradient if they already satisfy the requirement.
- [ ] **Step 4:** Run focused tests and inspect fixed-color references in the affected screens.

### Task 2: Theme regression verification

**Files:**
- Test all changed Settings/playlist surfaces under emulator configurations; add tests only for stable semantics, not pixel snapshots that would couple the suite to device rendering.

- [ ] **Step 1:** Run `:app:testDebugUnitTest` and `:app:assembleDebug`.
- [ ] **Step 2:** Switch between light, dark, and dynamic-color modes while Settings and playlist list/detail screens are visible.
- [ ] **Step 3:** Inspect dialogs, menus, empty states and bottom navigation; report any platform-only behavior that could not be verified.
