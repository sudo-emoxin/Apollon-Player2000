package com.auralis.player.playback

private const val MIN_FADE_MS = 1_000L
private const val MIN_TICK_MS = 100L
private const val MAX_IDLE_DELAY_MS = 10_000L
private const val SAFETY_MS = 300L

/**
 * How long the crossfade engine can sleep while no crossfade is running before it has to look at the player again.
 * It used to look every 100 ms for the whole track; nothing can happen before the fade window opens, so it now
 * sleeps until shortly before it, and re-checks at once on any seek, track change, pause or speed change (the
 * engine listens for those). Never longer than [MAX_IDLE_DELAY_MS], never shorter than [MIN_TICK_MS].
 *
 * [durationMs] <= 0 means unknown (re-checked when the player becomes ready).
 */
internal fun idleTickDelayMs(durationMs: Long, positionMs: Long, crossfadeMs: Long, speed: Float = 1f): Long {
    if (durationMs <= 0L) return 1_000L
    val fade = minOf(crossfadeMs, durationMs / 2)
    if (fade < MIN_FADE_MS) return MAX_IDLE_DELAY_MS // too short to crossfade; the next track re-checks
    val untilFadeMs = durationMs - positionMs - fade
    if (untilFadeMs <= 0L) return MIN_TICK_MS
    val wallMs = (untilFadeMs / speed.coerceAtLeast(0.25f)).toLong() - SAFETY_MS
    return wallMs.coerceIn(MIN_TICK_MS, MAX_IDLE_DELAY_MS)
}
