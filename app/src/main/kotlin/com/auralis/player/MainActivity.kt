package com.auralis.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.Surface
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.auralis.player.playback.PlayerController
import com.auralis.player.settings.AppSettings
import com.auralis.player.ui.components.AppLoadingScreen
import com.auralis.player.ui.navigation.AuralisNavGraph
import com.auralis.player.ui.theme.AuralisTheme
import com.auralis.player.ui.theme.LocalCompactMode
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** How long the loading screen takes to fade out once the app is ready. */
private const val LoadingFadeOutMillis = 300

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var playerController: PlayerController

    private val startup: StartupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest launches this Activity with a black starting theme, so the window is black (never
        // white) until the first frame. From here on it runs with the app's regular theme, as before.
        setTheme(R.style.Theme_Auralis)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Fresh launch (not a rotation): put the last queue back, paused. The loading screen waits for it.
        val sessionRestore = if (savedInstanceState == null) playerController.restoreLastSession() else null
        startup.begin(sessionRestore)

        setContent {
            val settingsViewModel: SettingsBridgeViewModel = hiltViewModel()
            val loadedSettings by settingsViewModel.loaded.collectAsState()
            val settings = loadedSettings ?: AppSettings()
            val startupFinished by startup.isReady.collectAsState()
            // Up until the database and saved session are ready AND the saved settings (theme, accent) are
            // applied; it ends the moment they are, with no minimum time.
            val loading = !startupFinished || loadedSettings == null

            RequestNotificationPermissionIfNeeded()

            AuralisTheme(settings = settings) {
                CompositionLocalProvider(LocalCompactMode provides settings.compactMode) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        val backgroundUri = settings.backgroundImageUri
                        val backgroundBitmap by rememberBackgroundBitmap(backgroundUri)
                        Box(Modifier.fillMaxSize()) {
                            backgroundBitmap?.let { bitmap ->
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                val isDark = settings.themeMode == com.auralis.player.settings.ThemeMode.DARK ||
                                    (settings.themeMode == com.auralis.player.settings.ThemeMode.SYSTEM && androidx.compose.foundation.isSystemInDarkTheme())
                                Box(
                                    Modifier.fillMaxSize().background(
                                        if (isDark) Color.Black.copy(alpha = 0.48f) else Color.White.copy(alpha = 0.58f),
                                    ),
                                )
                            }
                            Surface(modifier = Modifier.fillMaxSize(), color = Color.Transparent) {
                                AuralisNavGraph()
                            }
                            // Opaque black from its first frame (the screen fades its own logo in), so the
                            // app behind it can compose and load without ever showing through.
                            AnimatedVisibility(
                                visible = loading,
                                enter = EnterTransition.None,
                                exit = fadeOut(animationSpec = tween(LoadingFadeOutMillis)),
                            ) {
                                AppLoadingScreen()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberBackgroundBitmap(uriString: String?): androidx.compose.runtime.State<Bitmap?> {
    val context = LocalContext.current
    return produceState<Bitmap?>(initialValue = null, uriString) {
        value = if (uriString.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val uri = Uri.parse(uriString)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val metrics = context.resources.displayMetrics
                    var sampleSize = 1
                    while (bounds.outWidth / (sampleSize * 2) >= metrics.widthPixels &&
                        bounds.outHeight / (sampleSize * 2) >= metrics.heightPixels
                    ) {
                        sampleSize *= 2
                    }
                    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                }.getOrNull()
            }
        }
    }
}

/**
 * On Android 13+, the playback foreground service's notification stays
 * invisible without this runtime grant — asked for once, up front, rather
 * than only at the moment playback first starts, since that would mean
 * the very first song played has no visible transport notification.
 */
@Composable
private fun RequestNotificationPermissionIfNeeded() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* no UI change either way — Settings will surface this later */ }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
