# Auralis backlog implementation design

## Scope and authority

Implement the requested items from `AURALIS_NEXT_STEPS.md` against the current
`com.auralis.player` app. The older `com.auralis.music` tree and `_old_backup`
are archival and must remain untouched. Keep the current package/application ID
and pinned toolchain. Treat the hand-off list as hypotheses: confirm each item
against code before changing it. Preserve user library and settings data; use
explicit Room migrations for any persisted schema changes.

## Delivery sequence

1. **Baseline (complete):** `assembleDebug` succeeded. `testDebugUnitTest` is
   `NO-SOURCE`; add the requested tests alongside the relevant fixes/features.
2. **Reliability and correctness:** audit album grouping, scan throughput and
   durability, artwork backfill, missing media and revoked SAF access, duplicate
   hash reuse, library query costs, and sample-rate API handling. Address
   confirmed defects in small changes; use resumable background work for scans
   only after preserving current progress and cancellation behavior.
3. **Playback safety:** restrict untrusted MediaSession controllers, surface
   playback failures, release controller resources, validate sleep-timer edge
   cases, account for EQ on crossfade players, and move large queues to a
   durable representation if evidence warrants it.
4. **Audio controls:** finish the real player-bound equalizer with preamp,
   per-band labels, and saved user presets; add tag-based Replay Gain, output
   routing, headphone-disconnect behavior, and previous-button preference.
   Device-unsupported effects must be reported clearly and never presented as
   working controls.
5. **Library features:** favorites for albums/artists, system playlists in the
   Playlists tab, playlist artwork, and per-song folder/metadata actions.
6. **Player and settings polish:** artwork-derived player background, mini/full
   player transitions and gestures, mini-player progress; dynamic color,
   animation and notification preferences, default sleep duration, per-list
   sorting, format filters, and duplicate policy.
7. **Nice-to-have:** settings/playlist backup and restore, M3U import/export,
   sidecar lyrics, Android Auto browsing, smart playlists, listening stats,
   search history, and continue-listening home card.

## Architecture constraints

- Keep domain behavior in existing repositories/controllers; UI remains Compose.
- Use WorkManager for work that must survive process death, with progress and
  cancellation exposed through the existing scan UI.
- Apply audio effects to the active Media3 audio session and persist only
  controls that can be re-applied reliably.
- Preserve SAF document identity and playlist/favorite relationships when
  repairing scans or introducing database fields.
- Keep English as the default, add Persian translations, and verify RTL layout.
- Add tests with each milestone: pure unit tests for ordering/identity and
  playback decisions; Room tests for persistence; Compose tests for key flows;
  device-only behaviors remain explicitly listed for manual verification.

## Acceptance

Each confirmed backlog item has an implementation or a documented platform
limitation, relevant automated checks pass, `assembleDebug` succeeds, and no
data-destructive migration is introduced. Visual changes are reviewed on an
emulator/device before they are called complete. The final report separates
implemented, already-present, unsupported, and not-device-verified items.
