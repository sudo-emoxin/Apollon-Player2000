# Auralis Reliability Phase Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Correct confirmed library scanning defects and make large-library scans efficient and recoverable.

**Architecture:** Keep `com.auralis.player`; isolate metadata extraction from Room writes, preserve SAF document identity, and move durable scans to WorkManager with progress flowing through existing state. Persist schema changes with non-destructive migrations.

**Tech Stack:** Kotlin, Coroutines, Room, WorkManager, MediaMetadataRetriever, Compose, JUnit.

**Spec:** `docs/superpowers/specs/2026-10-10-auralis-backlog-design.md`

## Global Constraints
- Preserve `applicationId` `com.auralis.player` and pinned dependencies.
- Leave `_old_backup` unchanged.
- Never lose favorites, playlist memberships, or play history on metadata refresh.
- One broken or inaccessible file must not stop other files from scanning.
- Keep SAF document ID as song identity; do not use destructive migrations.

## Review Focus
- Missing album artist tags: tracks from one album must not split by track artist.
- Duplicate hashes: unchanged duplicate candidates must not be rehashed on every scan.
- Revoked SAF permission: report the affected folder and provide a regrant action.
- Empty or interrupted scans: must not mark a whole folder missing without evidence.
- Process death: queued scan resumes or reports a recoverable state without corrupting progress.

---

### Task 1: Lock scanner behavior with tests
**Files:** Test `app/src/test/kotlin/com/auralis/player/domain/util/TrackIdentityTest.kt`; modify only if behavior is wrong.
- [ ] Add tests for unchanged duplicate hashes and album grouping expectations.
- [ ] Run `:app:testDebugUnitTest`; confirm tests expose current failures.

### Task 2: Fix album artist grouping and hash reuse
**Files:** Modify `data/scanner/LibraryScanner.kt`, `data/local/dao/AlbumDao.kt`, album entities only if needed; add focused tests.
- [ ] Group missing album-artist tags under a consistent Various Artists identity; never fall back to each track artist.
- [ ] Cache known duplicate fingerprints without changing song identity or replacing existing rows.
- [ ] Test same-title albums, different track artists, unchanged duplicate files, and retagged files.

### Task 3: Backfill artwork and improve scan throughput
**Files:** Modify `data/scanner/LibraryScanner.kt`, `AudioMetadataExtractor.kt`, relevant DAOs and dispatcher bindings.
- [ ] Extract metadata with bounded concurrency while keeping Room mutations serialized/transactional.
- [ ] Throttle progress emissions and batch safe inserts.
- [ ] Revisit albums missing artwork without rescanning unchanged metadata unnecessarily.
- [ ] Test corrupt files, extraction errors, progress throttling, and artwork backfill.

### Task 4: Recoverable scan jobs and SAF repair
**Files:** Create scan `CoroutineWorker`; modify repository, scanner, DI, manifest, and Settings UI.
- [ ] Enqueue unique work per folder, expose progress/cancel, and resume after process death.
- [ ] Preserve empty-scan safeguards and serialized database updates.
- [ ] On revoked access, show the folder and relaunch `OpenDocumentTree`; persist the renewed grant.
- [ ] Test worker retries, cancellation, revoked grants, and no false missing-file marking.

### Task 5: Build and review
- [ ] Run focused unit tests, then `:app:testDebugUnitTest` and `:app:assembleDebug`.
- [ ] Review migrations, duplicate behavior, and Persian strings/RTL.
- [ ] Record device-only checks for process death and SAF provider behavior.

## Progress ledger — 2026-10-10

- Confirmed `com.auralis.player` is authoritative; `_old_backup` remains untouched.
- Baseline and each subsequent debug build reported `BUILD SUCCESSFUL`.
- Added a Room v1→v2 migration for duplicate-fingerprint caching; no destructive migration.
- Fixed album-artist fallback, cached known duplicate hashes, and clear cache on folder removal.
- SAF provider/query errors now abort before missing-file reconciliation, preserving existing library rows.
- Added artwork backfill for unchanged songs in albums without artwork.
- Added per-folder SAF permission renewal and immediate rescan.
- Added playback error skip/message, previous-button restart preference, system playlist shortcuts, EQ frequency-band labels/custom saved presets, and persisted album/artist favorites in detail and Library views (Room v2→v3 migration).
- Replaced app-scope scans with per-folder unique WorkManager jobs, retry on transient failures, persisted progress data, Settings cancellation, and optional scan-on-launch.
- Added unit tests for album-artist identity and track identity/hash duplicate decisions.
- Added a persisted EQ preamp attenuation slider, up to 20 custom saved EQ curves, per-band labels, plus a scan-on-launch preference.
- Added a user-controlled pause-on-headphone-disconnect behavior using Android's noisy-audio broadcast, plus an AndroidX audio-route button on Now Playing.
- Added mini-player progress and Now Playing artwork swipe-to-skip / double-tap seek gestures.
- Added four-way bounded metadata extraction in ordered 32-file batches; duplicate decisions and all Room writes remain sequential. Progress StateFlow updates are throttled and batch-final state is always published.
- Added focused tests for progress throttling; existing scanner identity and preset codec tests remain green.
- Added playlist cover images derived from the first available album artwork, with no database schema change.
- Added a persisted ReplayGain normalization switch; playback reads ID3/Vorbis track tags exposed by Media3, attenuates negative gains with player volume and applies positive gains through Android LoudnessEnhancer. Added parser unit tests and bounded gain/headroom behavior.
- Artist detail/list artwork now derives from the first available album cover and fills only empty artist artwork fields.
- Song row actions now open the SAF parent folder and re-extract metadata for one song while updating its existing row in place.
- Most recent `:app:testDebugUnitTest :app:assembleDebug` succeeded after these changes.
- Added persisted wallpaper-based Material You color schemes (Android 12+), preferred sleep timer, per-list song/album/artist sorting, and supported audio-format filters consumed by the scanner.
- Added duplicate-handling modes (SAF identity only or skip identical file content), persisted artwork-animation controls that affect cover and navigation transitions, and a shortcut into Android notification settings.
- Now Playing uses a low-opacity artwork-derived background; mini-player to full-player navigation has a short slide/fade transition; artwork swipes and double-tap seeking reverse appropriately in Persian RTL.
- Added per-song SAF folder opening and one-song metadata refresh; added recent-search history and a Home “Continue listening” card, plus the Most Played section.
- Fixed Persian Auralis spelling inconsistency and remaining directional icon/tab deprecations found during the RTL scan.
- Re-ran `:app:testDebugUnitTest :app:assembleDebug`; Gradle output reported `BUILD SUCCESSFUL`.
- Remaining: integration/Room/Compose tests; settings polish (dynamic color, animation behavior, default sleep timer, per-list sorting, file format filters, duplicate mode); RTL/accessibility audit; artwork-derived animated Now Playing/mini-player expansion; device visual review; nice-to-have import/export, lyrics, Android Auto, smart playlists, stats/search history, continue listening.
