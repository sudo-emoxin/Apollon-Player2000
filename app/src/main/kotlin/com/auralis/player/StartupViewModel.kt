package com.auralis.player

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.auralis.player.domain.repository.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Decides when the startup loading screen can go away.
 *
 * "Ready" means the real startup work has finished, and nothing more:
 *  - the library database is open (its schema checked or migrated) and answering queries, which is what
 *    every screen needs first; and
 *  - the last playback session has been put back in the player, so the mini player is there from the
 *    first frame instead of popping in afterwards.
 * Both run at the same time, so startup takes as long as the slower of the two. There is no minimum
 * display time: the moment both are done, [isReady] turns true.
 *
 * The saved settings (theme, accent colour) are the third requirement; MainActivity combines
 * [SettingsBridgeViewModel.loaded] with this, because it is the one that applies them.
 *
 * A step that fails is logged and counted as finished, and the whole wait is capped by [MAX_WAIT_MS],
 * so a stuck or broken step can never leave the app on the loading screen; the screens behind it
 * show their own empty or error states. Being a view model, [isReady] survives configuration changes
 * (e.g. a system dark-mode switch), so the loading screen does not come back when the Activity is recreated.
 */
@HiltViewModel
class StartupViewModel @Inject constructor(
    private val repository: MusicRepository,
) : ViewModel() {

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private var started = false

    /**
     * Starts the readiness check; later calls (an Activity recreated while this view model lives on) do nothing.
     * [sessionRestore] is the job restoring the last queue, or null when none was started (a recreated Activity).
     */
    fun begin(sessionRestore: Job?) {
        if (started) return
        started = true
        viewModelScope.launch {
            withTimeoutOrNull(MAX_WAIT_MS) {
                coroutineScope {
                    // Opens the database and runs the four count queries the Home screen reads first.
                    launch { attempt("library") { repository.observeLibraryStats().first() } }
                    if (sessionRestore != null) launch { attempt("session restore") { sessionRestore.join() } }
                }
            } ?: Log.w(TAG, "Startup did not finish within ${MAX_WAIT_MS}ms; showing the app anyway")
            _isReady.value = true
        }
    }

    private suspend fun attempt(step: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Startup step '$step' failed; continuing without it", e)
        }
    }

    private companion object {
        const val TAG = "Startup"

        /** A safety net, not a delay: reached only if a startup step hangs. */
        const val MAX_WAIT_MS = 5_000L
    }
}
