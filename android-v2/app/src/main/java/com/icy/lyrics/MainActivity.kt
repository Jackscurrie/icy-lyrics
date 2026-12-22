package com.icy.lyrics

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icy.lyrics.core.platform.auth.SpotifyAuthorizationLaunch
import com.icy.lyrics.ui.IcyLyricsApp
import com.icy.lyrics.ui.AppDestination
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.LocalOptionalMixedModePresentation
import com.icy.lyrics.ui.rememberAndroidIcyUiPlatform
import com.icy.lyrics.overlay.LyricsOverlayService
import com.icy.lyrics.overlay.OverlayPreferences
import com.icy.lyrics.overlay.OverlayIntroBanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private val phoneSession by phoneSessionLease()
  private val viewModel get() = phoneSession.viewModel
  private var spotifyAuthorizationJob: Job? = null
  private var spotifyAuthorizationLaunch: SpotifyAuthorizationLaunch? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // The player and Settings both draw dark surfaces, including in light system mode.
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    applySystemBars(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    setContent {
      val uiPlatform = rememberAndroidIcyUiPlatform()
      val phonePresentation = remember { CreatorSettingsPresentation(this@MainActivity) }
      CompositionLocalProvider(
        LocalIcyUiPlatform provides uiPlatform,
        LocalOptionalMixedModePresentation provides phonePresentation,
      ) {
        val state by viewModel.state.collectAsStateWithLifecycle()
        // Keep the active section while a library, legal or diagnostics detail page is open.
        var section by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(state.destination) {
          if (state.destination == AppDestination.PLAYER) section = null
        }
        val configuration = androidx.compose.ui.platform.LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        LaunchedEffect(isLandscape) { viewModel.setLandscape(isLandscape) }
        LaunchedEffect(state.settings.keepScreenAwake) {
          if (state.settings.keepScreenAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
          else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        val ttmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
          if (uri != null) viewModel.importTtml(uri) else viewModel.cancelTtmlImport()
        }
        val bluetoothPermission = rememberLauncherForActivityResult(
          ActivityResultContracts.RequestPermission(),
        ) { viewModel.refreshPermissions(it) }

        IcyLyricsApp(
          state = state,
          isLandscape = isLandscape,
          onOpenNotificationAccess = {
            startActivity((application as IcyLyricsApplication).container.mediaTracker.notificationAccessIntent())
          },
          onRequestBluetoothPermission = {
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
          },
          onPickTtml = {
            if (viewModel.prepareTtmlImport()) {
              ttmlPicker.launch(arrayOf("application/ttml+xml", "application/xml", "text/xml", "text/plain"))
            }
          },
          onNavigate = viewModel::navigate,
          onStepLandscape = viewModel::stepLandscape,
          onShowArtworkControls = viewModel::showArtworkControls,
          onPlayPause = viewModel::playPause,
          onPrevious = viewModel::previous,
          onNext = viewModel::next,
          onSeek = viewModel::seekTo,
          onReload = viewModel::reloadLyrics,
          onGlobalTimingOffset = viewModel::setGlobalTimingOffset,
          onBluetoothTimingOffset = viewModel::setBluetoothTimingOffset,
          onRememberBluetoothOffsets = viewModel::setRememberBluetoothOffsets,
          onMixedMediaSide = viewModel::setMixedMediaSide,
          onBackgroundStyle = viewModel::setBackgroundStyle,
          onBackgroundEnabled = viewModel::setBackgroundEnabled,
          onKeepScreenAwake = viewModel::setKeepScreenAwake,
          onUseLocalTtml = viewModel::setUseLocalTtml,
          onRevealEnabled = viewModel::setRevealEnabled,
          onSourceStrategy = viewModel::setSourceStrategy,
          onDebugEnabled = viewModel::setDebugEnabled,
          onIcyDatabaseEnabled = viewModel::setIcyDatabaseEnabled,
          onAppleMusicEnabled = viewModel::setAppleMusicEnabled,
          onAppleMusicTokenSharingConsent = viewModel::setAppleMusicTokenSharingConsent,
          onConnectSpotify = ::connectSpotify,
          onCancelSpotifyAuthorization = ::cancelSpotifyAuthorization,
          onDisconnectSpotify = viewModel::disconnectSpotify,
          onLrclibEnabled = viewModel::setLrclibEnabled,
          onShareDiagnostics = { shareDiagnostics(viewModel.diagnosticReport()) },
          onClearDiagnostics = viewModel::clearDiagnostics,
          onDeleteSavedLyrics = viewModel::deleteSavedLyrics,
          onDismissMessage = viewModel::clearTransientMessage,
          launchExperienceEnabled = true,
          settingsLayout = { back, entries ->
            PhoneSettings(
              this@MainActivity, state, section, { section = it }, back, entries,
            )
          },
          playerBottomBanner = {
            OverlayIntroBanner(onSetup = {
              section = OVERLAY_PAGE
              viewModel.navigate(AppDestination.SETTINGS)
            })
          },
        )
      }
    }
  }

  override fun onResume() {
    super.onResume()
    viewModel.refreshPermissions(hasPhoneBluetoothPermission())
    // Only restart an already opted-in overlay while a phone activity is visible.
    // Never request permission or launch a background service on first startup.
    OverlayPreferences(this).let { preferences ->
      if (preferences.options.value.enabled) LyricsOverlayService.start(this)
      preferences.close()
    }
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    applySystemBars(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
  }

  private fun connectSpotify() {
    if (spotifyAuthorizationJob?.isActive == true) return
    spotifyAuthorizationJob = lifecycleScope.launch {
      val authorization = viewModel.beginSpotifyAuthorization() ?: return@launch
      spotifyAuthorizationLaunch = authorization
      try {
        authorization.customTabsIntent().launchUrl(this@MainActivity, authorization.authorizationUri)
        viewModel.completeSpotifyAuthorization(authorization)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Throwable) {
        viewModel.failSpotifyAuthorization(authorization, error)
      } finally {
        if (spotifyAuthorizationLaunch === authorization) spotifyAuthorizationLaunch = null
      }
    }
  }

  private fun cancelSpotifyAuthorization() {
    val authorization = spotifyAuthorizationLaunch
    // Closing the accepted socket first makes cancellation immediate even if a
    // localhost client connected but never completed its HTTP request.
    authorization?.close()
    spotifyAuthorizationJob?.cancel()
    spotifyAuthorizationJob = null
    spotifyAuthorizationLaunch = null
    lifecycleScope.launch { viewModel.cancelSpotifyAuthorization(authorization) }
  }

  private fun shareDiagnostics(text: String) {
    startActivity(
      Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_SUBJECT, "Icy Lyrics diagnostics")
          putExtra(Intent.EXTRA_TEXT, text)
        },
        "Share diagnostics",
      ),
    )
  }

  private fun applySystemBars(immersive: Boolean) {
    // Keep the edge-to-edge contract from enableEdgeToEdge in BOTH orientations.
    // The Compose screens consume safeDrawing insets themselves. Fitting decor in
    // portrait would undo enableEdgeToEdge on older Android and double-pad content.
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).apply {
      systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      if (immersive) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }
  }
}
