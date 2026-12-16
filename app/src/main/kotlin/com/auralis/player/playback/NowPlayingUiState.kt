package com.auralis.player.playback

import com.auralis.player.domain.model.Song

data class NowPlayingUiState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    /** The player's play intent: true from the moment Play is pressed, even while the track is still loading. */
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queue: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val shuffleEnabled: Boolean = false,
    /** One of [androidx.media3.common.Player.REPEAT_MODE_OFF], `_ONE`, `_ALL`. */
    val repeatMode: Int = 0,
    val playbackSpeed: Float = 1f,
    /** Remaining time of a running minute-based sleep timer, or null when none is running. */
    val sleepTimerRemainingMs: Long? = null,
    /** True while "stop after this track" is armed. */
    val sleepAtEndOfTrack: Boolean = false,
) {
    val hasActiveMedia: Boolean get() = currentSong != null

    /**
     * What the play/pause icon shows. [isPlaying] only turns true once audio is actually running, which can be
     * seconds after Play is pressed (a file opened from a folder buffers first), so the icon also switches to
     * Pause while the track is loading after a press.
     */
    val showsPause: Boolean get() = isPlaying || (playWhenReady && isBuffering)
    val isSleepTimerActive: Boolean get() = sleepTimerRemainingMs != null || sleepAtEndOfTrack
}
