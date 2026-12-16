package com.auralis.player.playback

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.auralis.player.domain.model.Song
import com.auralis.player.R
import com.auralis.player.domain.repository.MusicRepository
import com.auralis.player.settings.PlaybackSnapshot
import com.auralis.player.settings.QueueStore
import com.auralis.player.settings.SettingsDataStore
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The single source of truth for playback state on the app side. Owns the
 * [MediaController] connection to [PlaybackService] and translates
 * Media3's item/index-based model back into the app's [Song]-based one by
 * keeping the queue it was last given and matching the player's current
 * index into it — the queue isn't re-derived from the player's MediaItems,
 * since those only round-trip a mediaId string, not a full [Song].
 */
@Singleton
class PlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MusicRepository,
    private val settingsDataStore: SettingsDataStore,
    private val queueStore: QueueStore,
    private val playbackBridge: PlaybackBridge,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectMutex = Mutex()
    private var controller: MediaController? = null
    private var positionTickerJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var tickCount = 0
    private var lastErrorSongId: Long? = null
    /**
     * True while an autoplay queue load is in flight. Media3 reports the new queue's first item as a
     * PLAYLIST_CHANGED transition, which can arrive before play() has taken effect (playWhenReady still
     * false); without this flag that first track was treated like a restored, paused queue and never counted.
     */
    @Volatile private var autoPlayLoadInFlight = false
    private var lastRecordedSongId: Long? = null
    private var lastRecordedAtMs = 0L
    @Volatile private var restartTrackOnPrevious = true
    @Volatile private var replayGainEnabled = false
    @Volatile private var replayGainDb = 0f

    private val _uiState = MutableStateFlow(NowPlayingUiState())
    val uiState: StateFlow<NowPlayingUiState> = _uiState.asStateFlow()

    /** The queue as [Song]s, kept in step with what was last handed to the player. */
    private var currentQueue: List<Song> = emptyList()

    /**
     * One request to save the playback state. [queue] is set only when the song ids have to be written (the queue
     * changed since they were last written); otherwise just the index, position and modes are saved.
     */
    private class PersistRequest(
        val queue: List<Song>?,
        val revision: Long,
        val index: Int,
        val positionMs: Long,
        val shuffleEnabled: Boolean,
        val repeatMode: Int,
    )

    // Saves go through one worker, in order. Conflated: a burst of queue edits or track changes is written once,
    // with the newest values, and the id list (the expensive part) is built on the IO thread, not the main thread.
    private val persistRequests = Channel<PersistRequest>(Channel.CONFLATED)
    @Volatile private var lastQueueWritten: List<Song>? = null

    /** Counts queue replacements. A saved state is only applied to the queue with the same revision (see QueueStore). */
    private var queueRevision = 0L
    private var revisionAssignedTo: List<Song>? = null

    init {
        scope.launch(Dispatchers.IO) {
            for (request in persistRequests) {
                try {
                    val queue = request.queue
                    if (queue != null) {
                        // The queue first, then the state that refers to it. If the process dies in between, the saved
                        // revisions differ at the next start and the stale index/position is dropped, not misapplied.
                        queueStore.save(queue.map { it.id }, request.revision)
                        lastQueueWritten = queue
                    }
                    settingsDataStore.savePlaybackState(
                        request.index, request.positionMs, request.shuffleEnabled, request.repeatMode, request.revision,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A failed save leaves the previous complete state; the next request tries again.
                }
            }
        }
    }
    init {
        scope.launch {
            settingsDataStore.settings.collect {
                restartTrackOnPrevious = it.restartTrackOnPrevious
                replayGainEnabled = it.replayGainEnabled
                applyPlaybackVolume()
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMetadata(metadata: Metadata) {
            replayGainDb = if (replayGainEnabled) ReplayGainParser.trackGainDb(metadata) ?: 0f else 0f
            applyPlaybackVolume()
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = controller ?: return
            val failedSong = currentQueue.getOrNull(player.currentMediaItemIndex)
            if (failedSong != null && lastErrorSongId != failedSong.id) {
                lastErrorSongId = failedSong.id
                Toast.makeText(context, context.getString(R.string.playback_error_skipping, failedSong.title), Toast.LENGTH_LONG).show()
            }
            // Continue through the queue so one corrupt or vanished document
            // cannot strand playback on a broken item. An errored player is IDLE, so it has to be
            // prepared again or the next track would be selected but never start.
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
            } else player.pause()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            syncStateFromPlayer(player)
            // The position only moves while playing, so it is only polled then (see startPositionTicker).
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) startPositionTicker()
            if (events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                )
            ) {
                persistSnapshot()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The queue ran out while "stop after this track" was armed: nothing left to stop.
            if (playbackState == Player.STATE_ENDED && _uiState.value.sleepAtEndOfTrack) cancelSleepTimer()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = controller ?: return
            replayGainDb = 0f
            applyPlaybackVolume()
            if (_uiState.value.sleepAtEndOfTrack &&
                (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            ) {
                // The track the user wanted to finish has ended: stop on the
                // start of the next one instead of playing it.
                player.pause()
                player.seekTo(0)
                cancelSleepTimer()
                syncStateFromPlayer(player)
                return
            }
            syncStateFromPlayer(player)
            // A restored (paused) queue loads its first item via a PLAYLIST_CHANGED
            // transition; that is not a play.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && !player.playWhenReady && !autoPlayLoadInFlight) return
            val song = currentQueue.getOrNull(player.currentMediaItemIndex) ?: return
            // The same load can be reported twice (locally, then confirmed by the service): count it once.
            val now = SystemClock.elapsedRealtime()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                song.id == lastRecordedSongId && now - lastRecordedAtMs < DUPLICATE_PLAY_WINDOW_MS
            ) return
            lastRecordedSongId = song.id
            lastRecordedAtMs = now
            scope.launch { repository.recordPlayed(song.id) }
        }
    }

    suspend fun playQueue(songs: List<Song>, startIndex: Int) {
        loadQueue(songs, startIndex, positionMs = 0L, autoPlay = true, requireEmptyPlayer = false)
    }

    /**
     * Replaces the queue with [songs] exactly as given and starts at the first one, with shuffle
     * mode off so playback follows the queue order. Because the queue is replaced rather than added
     * to, calling this repeatedly never piles up duplicate entries. (The caller randomizes the list
     * first when it wants a shuffled queue.)
     */
    suspend fun playInOrder(songs: List<Song>) {
        if (songs.isEmpty()) return
        ensureController().shuffleModeEnabled = false
        loadQueue(songs, 0, positionMs = 0L, autoPlay = true, requireEmptyPlayer = false)
    }

    /** Starts [songs] from a random track with shuffle switched on. */
    suspend fun playShuffled(songs: List<Song>) {
        if (songs.isEmpty()) return
        val started = loadQueue(songs, songs.indices.random(), positionMs = 0L, autoPlay = true, requireEmptyPlayer = false)
        if (started) {
            controller?.let {
                it.shuffleModeEnabled = true
                syncStateFromPlayer(it)
            }
        }
    }

    /**
     * Puts the last saved queue back in the player, paused, at the saved
     * position. Runs once at app start; does nothing if something is already
     * loaded (activity recreated while the service lived on) or the user has
     * already started playing by the time the saved songs are resolved.
     */
    fun restoreLastSession(): Job {
        return scope.launch {
            // Nothing in here may take the app down: an unreadable queue file, a failed database read or an invalid
            // entry just means "restore nothing" (or less); the saved data stays as it is.
            try {
                restoreSavedQueue()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("PlayerController", "Restoring the saved queue failed", e)
            }
        }
    }

    private suspend fun restoreSavedQueue() {
        run {
            if (currentQueue.isNotEmpty()) return
            queueStore.migrateLegacy(settingsDataStore)
            val snapshot = loadSavedPlayback() ?: return
            if (currentQueue.isNotEmpty()) return
            val songs = repository.getSongsByIds(snapshot.songIds)
            if (songs.isEmpty()) return

            // `songs` is an in-order subsequence of the saved ids (vanished songs are dropped).
            val plan = planRestoreStart(snapshot.songIds, songs.map { it.id }, snapshot.index, snapshot.positionMs)
            val start = plan.startIndex
            val savedPositionMs = plan.positionMs

            val loaded = loadQueue(songs, start, savedPositionMs, autoPlay = false, requireEmptyPlayer = true)
            if (loaded) {
                controller?.let {
                    it.shuffleModeEnabled = snapshot.shuffleEnabled
                    it.repeatMode = snapshot.repeatMode
                    syncStateFromPlayer(it)
                }
            }
        }
    }

    /**
     * The saved queue joined with its playback state. The index and position are used only when the state was saved for
     * this very queue revision; after an interrupted save they are dropped (playback restarts at the first track).
     */
    private suspend fun loadSavedPlayback(): PlaybackSnapshot? {
        val queue = queueStore.load()
        if (queue.songIds.isEmpty()) return null
        val state = settingsDataStore.playbackState.first()
        // New revisions continue from the saved one, so a later save always looks newer than what is on disk.
        queueRevision = maxOf(queueRevision, queue.revision)
        val matches = state.revision == queue.revision
        return PlaybackSnapshot(
            songIds = queue.songIds,
            index = if (matches) state.index else 0,
            positionMs = if (matches) state.positionMs else 0L,
            shuffleEnabled = state.shuffleEnabled,
            repeatMode = state.repeatMode,
        )
    }

    private suspend fun loadQueue(
        songs: List<Song>,
        startIndex: Int,
        positionMs: Long,
        autoPlay: Boolean,
        requireEmptyPlayer: Boolean,
    ): Boolean {
        if (songs.isEmpty()) return false
        val player = ensureController()

        // Resolve each song's URI, keeping only the ones that resolved. The
        // queue the UI sees (currentQueue) must stay index-aligned with the
        // MediaItems handed to the player, so both are built from the same
        // filtered pairs. If the song the user tapped was itself dropped,
        // the start index is remapped to the first surviving song at or
        // after it.
        // Resolved off the main thread: a queue can hold thousands of songs (tapping one in the Library
        // queues the whole list), and building that many MediaItems on the UI thread froze the tap.
        val resolved = withContext(Dispatchers.Default) {
            songs.mapIndexedNotNull { originalIndex, song ->
                repository.resolvePlayableUri(song)?.let { uri ->
                    Triple(originalIndex, song, MediaItemFactory.from(song, uri))
                }
            }
        }
        if (resolved.isEmpty()) return false
        if (requireEmptyPlayer && player.mediaItemCount > 0) return false

        val items = resolved.map { it.third }
        val clampedStartIndex = resolved
            .indexOfFirst { it.first >= startIndex }
            .let { if (it == -1) resolved.lastIndex else it }
        val exactStart = resolved[clampedStartIndex].first == startIndex

        currentQueue = resolved.map { it.second }
        autoPlayLoadInFlight = autoPlay
        player.setMediaItems(items, clampedStartIndex, if (exactStart) positionMs else 0L)
        player.prepare()
        if (autoPlay) player.play()
        autoPlayLoadInFlight = false
        syncStateFromPlayer(player)
        startPositionTicker()
        return true
    }

    fun togglePlayPause() = runWhenConnected { player ->
        val state = player.playbackState
        // Decide on the play intent, not on isPlaying: isPlaying is false while a track is still loading, so a
        // second tap used to call play() again instead of pausing.
        if (player.playWhenReady && state != Player.STATE_IDLE && state != Player.STATE_ENDED) {
            player.pause()
            return@runWhenConnected
        }
        // A player that stopped on an error (or after the queue was cleared) is IDLE and one that finished the
        // queue is ENDED; play() alone does nothing in either state, so the button looked dead.
        if (state == Player.STATE_IDLE) player.prepare()
        else if (state == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }

    fun skipNext() = runWhenConnected { if (it.hasNextMediaItem()) it.seekToNext() }

    fun skipPrevious() = runWhenConnected { player ->
        if (restartTrackOnPrevious && player.currentPosition > PREVIOUS_RESTART_THRESHOLD_MS) {
            player.seekTo(0)
        } else if (player.hasPreviousMediaItem()) {
            // Not seekToPrevious(): Media3 would itself restart the track after 3 s, which would
            // ignore the "restart on previous" setting when it is switched off.
            player.seekToPreviousMediaItem()
        } else if (restartTrackOnPrevious) {
            player.seekTo(0)
        }
    }

    fun toggleShuffle() = runWhenConnected { player ->
        player.shuffleModeEnabled = !player.shuffleModeEnabled
        syncStateFromPlayer(player)
    }

    /** Cycles off -> all -> one -> off. */
    fun cycleRepeatMode() = runWhenConnected { player ->
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        syncStateFromPlayer(player)
    }

    // --- Playback speed and sleep timer ---------------------------------------

    // Setting a value (not toggling): every queued command applies the newest request, so a speed chosen earlier
    // can never land after a later one while the connection is being rebuilt.
    @Volatile private var requestedSpeed = 1f

    fun setPlaybackSpeed(speed: Float) {
        requestedSpeed = speed
        runWhenConnected { player ->
            player.setPlaybackSpeed(requestedSpeed)
            syncStateFromPlayer(player)
        }
    }

    /** Pauses playback after [minutes]. Replaces any timer already running. */
    fun startSleepTimer(minutes: Int) {
        if (minutes <= 0) return
        cancelSleepTimer()
        val endAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        _uiState.value = _uiState.value.copy(sleepTimerRemainingMs = minutes * 60_000L)
        sleepTimerJob = scope.launch {
            while (true) {
                val remaining = endAt - SystemClock.elapsedRealtime()
                if (remaining <= 0) break
                _uiState.value = _uiState.value.copy(sleepTimerRemainingMs = remaining)
                delay(1_000)
            }
            controller?.pause()
            _uiState.value = _uiState.value.copy(sleepTimerRemainingMs = null)
            sleepTimerJob = null
        }
    }

    /** Lets the current track finish, then stops instead of starting the next. */
    fun sleepAtEndOfCurrentTrack() {
        cancelSleepTimer()
        playbackBridge.setSleepAtEndOfTrack(true)
        _uiState.value = _uiState.value.copy(sleepAtEndOfTrack = true)
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        playbackBridge.setSleepAtEndOfTrack(false)
        _uiState.value = _uiState.value.copy(sleepTimerRemainingMs = null, sleepAtEndOfTrack = false)
    }

    // --- Queue editing -------------------------------------------------------
    // currentQueue is edited first, then the same edit is sent to the player,
    // so the app-side list and the player's timeline stay index-aligned.

    fun skipToQueueItem(index: Int) {
        val player = controller ?: return
        if (index !in currentQueue.indices) return
        player.seekToDefaultPosition(index)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    /**
     * Adds [song] right after the current one ([playNext]) or at the end of
     * the queue. If nothing is queued yet, the song simply starts playing.
     */
    suspend fun enqueue(song: Song, playNext: Boolean) {
        val player = controller
        if (player == null || currentQueue.isEmpty()) {
            playQueue(listOf(song), 0)
            return
        }
        val uri = repository.resolvePlayableUri(song) ?: return
        val index = if (playNext) (player.currentMediaItemIndex + 1).coerceIn(0, currentQueue.size) else currentQueue.size
        currentQueue = currentQueue.toMutableList().also { it.add(index, song) }
        player.addMediaItem(index, MediaItemFactory.from(song, uri))
        syncStateFromPlayer(player)
    }

    /**
     * Adds all of [songs], keeping their order, right after the current track ([playNext]) or at the end of the
     * queue, in ONE player call instead of one call, state copy and snapshot write per song. The resulting queue
     * is the same as repeated [enqueue] calls. With nothing queued the songs simply start playing, in order.
     */
    suspend fun enqueueAll(songs: List<Song>, playNext: Boolean) {
        if (songs.isEmpty()) return
        val player = controller
        if (player == null || currentQueue.isEmpty()) {
            playQueue(songs, 0)
            return
        }
        val resolved = withContext(Dispatchers.Default) {
            songs.mapNotNull { song ->
                repository.resolvePlayableUri(song)?.let { uri -> song to MediaItemFactory.from(song, uri) }
            }
        }
        if (resolved.isEmpty()) return
        // The queue may have been cleared while the URIs were being resolved.
        if (currentQueue.isEmpty()) {
            playQueue(resolved.map { it.first }, 0)
            return
        }
        val index = if (playNext) (player.currentMediaItemIndex + 1).coerceIn(0, currentQueue.size) else currentQueue.size
        currentQueue = currentQueue.toMutableList().also { it.addAll(index, resolved.map { pair -> pair.first }) }
        player.addMediaItems(index, resolved.map { it.second })
        syncStateFromPlayer(player)
    }

    fun clearQueue() {
        val player = controller ?: return
        currentQueue = emptyList()
        player.stop()
        player.clearMediaItems()
        syncStateFromPlayer(player)
        // An empty queue is saved explicitly (through the same ordered worker, so no older save can land after it).
        revisionAssignedTo = currentQueue
        persistRequests.trySend(PersistRequest(emptyList(), ++queueRevision, 0, 0L, false, Player.REPEAT_MODE_OFF))
    }

    fun moveQueueItem(from: Int, to: Int) {
        val player = controller ?: return
        if (from !in currentQueue.indices || to !in currentQueue.indices || from == to) return
        currentQueue = currentQueue.toMutableList().also { it.add(to, it.removeAt(from)) }
        player.moveMediaItem(from, to)
        syncStateFromPlayer(player)
    }

    fun removeQueueItem(index: Int) {
        val player = controller ?: return
        if (index !in currentQueue.indices) return
        currentQueue = currentQueue.toMutableList().also { it.removeAt(index) }
        player.removeMediaItem(index)
        syncStateFromPlayer(player)
    }

    /**
     * Called after Edit File changed tags: swaps the fresh [Song] data into the queue so titles, artists and
     * covers update everywhere. The playing item is left alone in the player (replacing it would restart it);
     * its notification text refreshes on the next track change.
     */
    suspend fun refreshSongs(songIds: Set<Long>) {
        if (currentQueue.none { it.id in songIds }) return
        val player = controller ?: return
        val fresh = repository.getSongsByIds(songIds.toList()).associateBy { it.id }
        currentQueue = currentQueue.map { fresh[it.id] ?: it }
        val playing = player.currentMediaItemIndex
        currentQueue.forEachIndexed { index, song ->
            if (index != playing && song.id in songIds && index < player.mediaItemCount) {
                repository.resolvePlayableUri(song)?.let { uri -> player.replaceMediaItem(index, MediaItemFactory.from(song, uri)) }
            }
        }
        syncStateFromPlayer(player)
    }

    fun seekTo(positionMs: Long) {
        runWhenConnected { it.seekTo(positionMs) }
        // Reflect the seek immediately rather than waiting for the next
        // ticker tick, so a dragged slider doesn't visibly snap back first.
        _uiState.value = _uiState.value.copy(positionMs = positionMs)
    }

    private suspend fun ensureController(): MediaController = connectMutex.withLock {
        // A controller whose service went away is dead: commands to it are silently dropped, so it is not reused.
        controller?.takeIf { it.isConnected }?.let { return@withLock it }

        val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val newController = MediaController.Builder(context, sessionToken)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(disconnected: MediaController) {
                    // The playback service ended (not just the UI). Forget the controller, and the queue the
                    // dead player held, so the next command reconnects and rebuilds the saved queue (paused)
                    // before it runs, instead of being dropped.
                    if (controller === disconnected) {
                        controller = null
                        currentQueue = emptyList()
                        needsRestore = true
                        // The dead player is not playing; show that, so the user's next tap means "play".
                        _uiState.value = _uiState.value.copy(isPlaying = false, playWhenReady = false, isBuffering = false)
                    }
                    disconnected.release()
                }
            })
            .buildAsync()
            .await()
        newController.addListener(playerListener)
        newController.volume = volumeForGain(0f)
        controller = newController
        everConnected = true
        newController
    }

    // --- Reconnection ---------------------------------------------------------

    private var everConnected = false
    private var needsRestore = false

    private val commands = CommandCoordinator<MediaController>(
        scope = scope,
        live = { controller?.takeIf { it.isConnected } },
        hasEverConnected = { everConnected },
        reconnect = { reconnect() },
    )

    /**
     * Runs a transport command on the live controller. If the service connection was lost, the command waits for a
     * bounded reconnect (and the paused restore of the saved queue) instead of being dropped; see [CommandCoordinator].
     */
    private fun runWhenConnected(command: (MediaController) -> Unit) = commands.run(command)

    /** At most [RECONNECT_ATTEMPTS] tries with growing pauses, so a service that cannot start never loops forever. */
    private suspend fun reconnect(): MediaController? {
        repeat(RECONNECT_ATTEMPTS) { attempt ->
            try {
                val player = ensureController()
                if (needsRestore) {
                    needsRestore = false
                    restoreLastSession().join()
                }
                // The service can drop again while the queue is being restored; that attempt then counts as failed
                // (onDisconnected has already marked the restore as needed again) instead of the command going
                // to a dead controller.
                if (player.isConnected) return player
                delay(RECONNECT_BASE_DELAY_MS shl attempt)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(RECONNECT_BASE_DELAY_MS shl attempt)
            }
        }
        return null
    }

    private fun syncStateFromPlayer(player: Player) {
        val index = player.currentMediaItemIndex
        val song = currentQueue.getOrNull(index)
        _uiState.value = _uiState.value.copy(
            currentSong = song,
            isPlaying = player.isPlaying,
            playWhenReady = player.playWhenReady,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            durationMs = player.duration.coerceAtLeast(0L),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            queue = currentQueue,
            currentIndex = index,
            hasNext = player.hasNextMediaItem(),
            hasPrevious = player.hasPreviousMediaItem(),
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            playbackSpeed = player.playbackParameters.speed,
        )
    }

    /** Saves the queue and position so playback can be restored after the process dies. */
    private fun persistSnapshot() {
        val player = controller ?: return
        requestPersist(player)
    }

    private fun requestPersist(player: Player) {
        val queue = currentQueue
        // An empty queue means nothing has been loaded yet (e.g. a freshly
        // started service); never overwrite a good snapshot with that.
        if (queue.isEmpty()) return
        if (queue !== revisionAssignedTo) {
            revisionAssignedTo = queue
            queueRevision++
        }
        persistRequests.trySend(
            PersistRequest(
                // The queue list is replaced on every edit, so a different reference means different ids.
                queue = queue.takeIf { it !== lastQueueWritten },
                revision = queueRevision,
                index = player.currentMediaItemIndex.coerceAtLeast(0),
                positionMs = player.currentPosition.coerceAtLeast(0L),
                shuffleEnabled = player.shuffleModeEnabled,
                repeatMode = player.repeatMode,
            ),
        )
    }

    /** The periodic checkpoint: the same ordered save, which skips the song ids unless the queue changed. */
    private fun persistPosition(player: Player) = requestPersist(player)

    /**
     * Publishes the playback position twice a second, but only while something is actually playing: it
     * used to run forever, so every screen that observes the player state (mini player, Now Playing,
     * queue) was recomposed twice a second even while paused or in the background. Pausing, seeking and
     * every other state change publish the position through [syncStateFromPlayer] instead, and
     * IS_PLAYING_CHANGED restarts the loop when playback resumes.
     */
    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                val player = controller ?: break
                if (!player.isPlaying) break
                _uiState.value = _uiState.value.copy(positionMs = player.currentPosition.coerceAtLeast(0L))
                // Checkpoint the position about every 5 s while playing.
                tickCount++
                if (tickCount % 10 == 0) persistPosition(player)
                delay(500)
            }
        }
    }

    private fun applyPlaybackVolume() {
        controller?.volume = volumeForGain((if (replayGainEnabled) replayGainDb else 0f).coerceAtMost(0f))
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
        addListener(
            {
                try {
                    cont.resume(get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        cont.invokeOnCancellation { cancel(true) }
    }

    private companion object {
        const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L
        private const val RECONNECT_ATTEMPTS = 3
        private const val RECONNECT_BASE_DELAY_MS = 500L
        const val DUPLICATE_PLAY_WINDOW_MS = 2_000L
        fun volumeForGain(db: Float): Float = Math.pow(10.0, db.coerceIn(-36f, 0f).toDouble() / 20.0).toFloat()
    }
}
