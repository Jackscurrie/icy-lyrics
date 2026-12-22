package com.icy.lyrics.androidauto

import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icy.lyrics.hasPhoneBluetoothPermission
import com.icy.lyrics.phoneSessionLease
import com.icy.lyrics.core.platform.storage.TrackKeys
import com.icy.lyrics.ui.AppEntryExperiencePhase
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.LandscapeMode
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.LocalOptionalMixedModePresentation
import com.icy.lyrics.ui.LyricsUiStatus
import com.icy.lyrics.ui.MixedMediaSide
import com.icy.lyrics.ui.PlayerHost
import com.icy.lyrics.ui.icyColors
import com.icy.lyrics.ui.icyTypography
import com.icy.lyrics.ui.rememberAndroidIcyUiPlatform
import com.icy.lyrics.ui.rememberReducedMotionEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow

internal const val ACTION_PREVIEW_CAR_SCREEN = "com.icy.lyrics.github.action.PREVIEW_CAR_SCREEN"

/** Only the host decides when the projected activity may be launched or resumed. */
class IcyLyricsCarActivity : ComponentActivity() {
  private val lease by phoneSessionLease()
  private val launchCheck by lazy { CarLaunchCheck(this) }
  private val displays by lazy { getSystemService(DisplayManager::class.java) }
  private var initialDisplay = Display.DEFAULT_DISPLAY
  private val displayListener = object : DisplayManager.DisplayListener {
    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayChanged(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) {
      // Some hosts reparent the task to the handset as they tear down projection.
      // Leave the existing phone activity and any unsaved creator work alone.
      if (displayId == initialDisplay) finish()
    }
  }
  private val accessObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
    override fun onChange(selfChange: Boolean) {
      // The user can finish phone setup without ever pausing the car activity.
      if (!isFinishing && !isDestroyed) lease.viewModel.refreshPermissions(hasPhoneBluetoothPermission())
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
    initialDisplay = savedInstanceState?.getInt(DISPLAY_KEY) ?: display?.displayId ?: Display.DEFAULT_DISPLAY
    if (initialDisplay != Display.DEFAULT_DISPLAY) displays.registerDisplayListener(displayListener, null)
    val preview = intent.action == ACTION_PREVIEW_CAR_SCREEN && initialDisplay == Display.DEFAULT_DISPLAY
    val preferences = if (CarDisplayPreferences.projected(intent, initialDisplay)) CarDisplayPreferences(this) else null
    val model = lease.viewModel
    setContent {
      val state by model.state.collectAsStateWithLifecycle()
      LaunchedEffect(state.settings.keepScreenAwake) {
        if (state.settings.keepScreenAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
      CompositionLocalProvider(LocalIcyUiPlatform provides rememberAndroidIcyUiPlatform()) {
        MaterialTheme(colorScheme = icyColors(), typography = icyTypography()) {
          val controls = remember(model) {
            CarControls(model::playPause, model::previous, model::next, model::seekTo, model::reloadLyrics)
          }
          Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            if (preview) {
              CarScreenPreview(state, controls, onClose = ::finish)
            } else {
              CarScreen(state, controls, preferences, timing = model.playbackBackend.takeIf { preferences != null })
            }
          }
        }
      }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    outState.putInt(DISPLAY_KEY, initialDisplay)
    super.onSaveInstanceState(outState)
  }

  override fun onStart() {
    super.onStart()
    if (initialDisplay != Display.DEFAULT_DISPLAY && display?.displayId == initialDisplay) {
      launchCheck.record(intent, initialDisplay, window.decorView)
    }
    contentResolver.registerContentObserver(
      Settings.Secure.getUriFor("enabled_notification_listeners"), false, accessObserver,
    )
  }

  override fun onResume() {
    super.onResume()
    if (initialDisplay != Display.DEFAULT_DISPLAY && displays.getDisplay(initialDisplay) == null) {
      finish()
      return
    }
    lease.viewModel.refreshPermissions(hasPhoneBluetoothPermission())
  }

  override fun onStop() {
    if (initialDisplay != Display.DEFAULT_DISPLAY) launchCheck.stopped()
    contentResolver.unregisterContentObserver(accessObserver)
    super.onStop()
  }

  override fun onDestroy() {
    if (initialDisplay != Display.DEFAULT_DISPLAY) displays.unregisterDisplayListener(displayListener)
    super.onDestroy()
  }

  private companion object {
    const val DISPLAY_KEY = "carDisplayId"
  }
}

internal class CarControls(
  val playPause: () -> Unit,
  val previous: () -> Unit,
  val next: () -> Unit,
  val seek: (Long) -> Unit,
  val reload: () -> Unit,
)

/** Playback and provider results arrive on separate collectors. Never pair the
 * previous track's words with a new title. A metadata-only session can resolve
 * to a Spotify URI, in which case the resolver records the original key hash. */
internal fun IcyLyricsUiState.currentCarLyrics(): LyricsUiStatus {
  val song = nowPlaying ?: return LyricsUiStatus.Idle
  val ready = lyrics as? LyricsUiStatus.Ready ?: return lyrics
  val key = ready.document.metadata.trackUri ?: return ready // local preview or decoded passenger scene
  val track = song.identity
  if (key == track.exactStorageKey) return ready
  if (TrackKeys.mayUseMetadataFallback(track) && key.startsWith("spotify:track:") &&
    diagnostics.trackUri == "sha256:${TrackKeys.privacyHash(track.exactStorageKey)}") return ready
  return LyricsUiStatus.Loading()
}

/** Keep the shared song, document, clock and timing. Never navigate the phone's UI from this display. */
@Composable
internal fun CarScreen(
  state: IcyLyricsUiState,
  controls: CarControls,
  preferences: CarDisplayPreferences? = null,
  passenger: Boolean = false,
  timing: CarTimingBackend? = null,
) {
  if (!state.notificationAccess || state.nowPlaying == null) {
    // No phone permission dialogs, document pickers or navigation in the car.
    CarWaitingScreen(state, preferences)
    return
  }
  val initial = remember(preferences) { preferences?.read() ?: CarLayout() }
  var mode by rememberSaveable { mutableStateOf(initial.mode) }
  var controlsRequest by remember { mutableIntStateOf(0) }
  var options by rememberSaveable { mutableStateOf(false) }
  var adjusting by rememberSaveable { mutableStateOf<String?>(null) }
  var sideOverride by rememberSaveable { mutableStateOf(initial.side) }
  var backgroundOverride by rememberSaveable { mutableStateOf(initial.background) }
  fun applyLayout(layout: CarLayout) {
    mode = layout.mode
    sideOverride = layout.side
    backgroundOverride = layout.background
    preferences?.write(layout)
  }
  val side = sideOverride ?: state.settings.mixedMediaSide
  val background = backgroundOverride ?: state.settings.backgroundEnabled
  LaunchedEffect(controlsRequest) {
    if (controlsRequest > 0) {
      delay(3_000)
      controlsRequest = 0
    }
  }
  BackHandler(enabled = options || controlsRequest > 0) {
    if (adjusting != null) adjusting = null else options = false
    controlsRequest = 0
  }
  if (timing != null && adjusting != null) {
    val selection by timing.selection.collectAsStateWithLifecycle()
    val car = selection.active
    if (car != null && car.id == adjusting) {
      CarTimingPlayer(state, car, timing, controls.playPause, controls.seek) {
        adjusting = null
        options = false
      }
      return
    }
    LaunchedEffect(Unit) { adjusting = null }
  }

  BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    // Fit the same four views on narrow portrait head units and on the phone preview.
    val density = LocalDensity.current
    val scale = minOf(1f, maxWidth / 540.dp, maxHeight / 285.dp).coerceAtLeast(0.1f)
    val presentation = remember(side) { AndroidAutoMixedModePresentation(side) }
    CompositionLocalProvider(
      LocalDensity provides Density(density.density * scale, density.fontScale),
      LocalOptionalMixedModePresentation provides presentation,
    ) {
      PlayerHost(
        state = state.copy(
          lyrics = state.currentCarLyrics(),
          landscapeMode = mode,
          artworkControlsVisible = controlsRequest > 0,
          settings = state.settings.copy(mixedMediaSide = side, backgroundEnabled = background),
        ),
        isLandscape = true,
        onOpenNotificationAccess = {},
        onSettings = { options = true },
        onPickTtml = {},
        onStepLandscape = { direction ->
          applyLayout(CarLayout(mode.step(direction), sideOverride, backgroundOverride))
          controlsRequest = 0
        },
        onShowArtworkControls = { controlsRequest++ },
        onPlayPause = controls.playPause,
        onPrevious = controls.previous,
        onNext = controls.next,
        onSeek = controls.seek,
        onReload = controls.reload,
        entryPhase = AppEntryExperiencePhase.CONTENT,
        reducedMotion = rememberReducedMotionEnabled(),
        landscapeRemoteCommands = emptyFlow(),
        onLandscapeRemoteActivateWithoutSelection = null,
        tvLandscapeChrome = null,
      )
    }
    if (options) {
      Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
          modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          IcyText(if (passenger) "Passenger display" else "Car display",
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
          if (timing != null) ParkedCarTiming(timing) { adjusting = it }
          TextButton(onClick = {
            val moveTo = if (side == MixedMediaSide.LEFT) MixedMediaSide.RIGHT else MixedMediaSide.LEFT
            applyLayout(CarLayout(LandscapeMode.MIXED, moveTo, backgroundOverride))
            options = false
          }) { IcyText(if (side == MixedMediaSide.LEFT) "Move controls to the right" else "Move controls to the left") }
          TextButton(onClick = { applyLayout(CarLayout(mode, sideOverride, !background)) }) {
            IcyText(if (background) "Hide background" else "Show background")
          }
          if (!passenger) {
            TextButton(onClick = {
              controls.reload()
              options = false
            }) { IcyText("Reload lyrics") }
          }
          if (preferences != null) {
            TextButton(onClick = {
              applyLayout(CarLayout())
              options = false
            }) { IcyText("Reset car layout") }
          }
          Button(onClick = { options = false }) { IcyText("Back to player") }
        }
      }
    }
  }
}

@Composable
private fun CarWaitingScreen(state: IcyLyricsUiState, preferences: CarDisplayPreferences?) {
  // This subtree leaves composition as soon as live playback is available.
  var sample by rememberSaveable { mutableStateOf(false) }
  if (sample) {
    BackHandler { sample = false }
    SamplePlayer(state, preferences)
    return
  }
  Column(
    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
      .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
  ) {
    IcyText("Icy Lyrics", color = MaterialTheme.colorScheme.primary,
      style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    IcyText(
      if (state.notificationAccess) "Play a song in Spotify to see lyrics here."
      else "Open Icy Lyrics on your phone and allow notification access.",
      style = MaterialTheme.typography.titleLarge,
      textAlign = TextAlign.Center,
    )
    Button(onClick = { sample = true }) { IcyText("Try sample lyrics") }
  }
}
