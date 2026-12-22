package com.icy.lyrics

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icy.lyrics.core.lyrics.model.LyricToken
import com.icy.lyrics.core.lyrics.model.SyllableLyricLine
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.model.VocalLine
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.AppDestination
import com.icy.lyrics.ui.AppSettings
import com.icy.lyrics.ui.IcyLyricsApp
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.IcyUiPlatform
import com.icy.lyrics.ui.LandscapeMode
import com.icy.lyrics.ui.LandscapeRemoteCommand
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.LocalOptionalMixedModePresentation
import com.icy.lyrics.ui.LyricsUiStatus
import com.icy.lyrics.ui.TvLandscapeChrome
import com.icy.lyrics.ui.rememberAndroidIcyUiPlatform
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real optimized player, canvas and settings with local input only.
 * The host is the actual manifest activity, but its UI content is replaced using
 * Activity.setContent, not private field reflection. All transport/seek callbacks
 * below are local counters: no media session, Spotify, permissions or saved data
 * are changed. Activity key-dispatch policy remains covered by the TV mapper tests.
 */
@RunWith(AndroidJUnit4::class)
class TvPlayerReleaseDeviceTest {
  @get:Rule val compose = createAndroidComposeRule<TvMainActivity>()
  private val state = mutableStateOf(fixtureState())
  private val compact = mutableStateOf(false)
  private val controls = mutableStateOf(false)
  private val commands = MutableSharedFlow<LandscapeRemoteCommand>(extraBufferCapacity = 8)
  private val seeks = mutableListOf<Long>()
  private var playPauseCount = 0
  private var previousCount = 0
  private var nextCount = 0

  @Test
  fun fourModesRenderWrappedWordTimedLyricsAtWideAndResizedBounds() {
    mountPlayer()
    val artworkHashes = mutableSetOf<Int>()
    for (resized in listOf(false, true)) {
      compose.runOnIdle {
        compact.value = resized
        state.value = state.value.copy(landscapeMode = LandscapeMode.ARTWORK_ONLY)
      }
      settle()
      val modeHashes = mutableSetOf<Int>()
      for (mode in LandscapeMode.entries) {
        compose.runOnIdle { assertEquals(mode, state.value.landscapeMode) }
        if (mode != LandscapeMode.LYRICS) {
          compose.onNodeWithContentDescription("Album artwork").assertIsDisplayed()
        }
        if (mode == LandscapeMode.MIXED || mode == LandscapeMode.ARTWORK_TITLES) {
          compose.onNodeWithText(TITLE).assertIsDisplayed()
        }
        if (resized && mode == LandscapeMode.MIXED) {
          val titleLayouts = mutableListOf<TextLayoutResult>()
          compose.onNodeWithText(TITLE).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(titleLayouts)
          }
          assertTrue("Compact TV title must wrap instead of truncating", titleLayouts.single().lineCount > 1)
          assertTrue("Wrapped title must remain fully laid out", !titleLayouts.single().hasVisualOverflow)
        }
        if (mode == LandscapeMode.MIXED || mode == LandscapeMode.LYRICS) {
          compose.onNodeWithContentDescription(CURRENT_LINE).assertIsDisplayed()
        }
        val frame = capture("${if (resized) "resized" else "wide"}-${mode.name.lowercase()}.png")
        modeHashes += frame
        if (mode == LandscapeMode.ARTWORK_ONLY) artworkHashes += frame
        if (mode != LandscapeMode.LYRICS) {
          compose.onNodeWithContentDescription("Next fullscreen mode").performClick()
          settle()
        }
      }
      assertEquals("All four modes must render distinct frames", 4, modeHashes.size)
    }
    assertEquals("Resizing must change the measured/rendered frame", 2, artworkHashes.size)

    // Change the paused playback sample within the same line. The real word
    // highlight must respond even though the deterministic frame clock is frozen.
    compose.runOnIdle {
      state.value = state.value.copy(nowPlaying = state.value.nowPlaying!!.copy(positionMs = 4_250))
    }
    settle()
    val early = capture("word-highlight-early.png")
    compose.runOnIdle {
      state.value = state.value.copy(nowPlaying = state.value.nowPlaying!!.copy(positionMs = 7_250))
    }
    settle()
    val later = capture("word-highlight-later.png")
    assertNotEquals("Word-timed playback samples must change the real canvas", early, later)
  }

  @Test
  fun remoteLyricSelectionSeeksAndRealTransportSettingsBackCallbacksWork() {
    mountPlayer()
    compose.waitUntil(10_000) { commands.subscriptionCount.value > 0 }
    send(LandscapeRemoteCommand.NEXT_LYRIC)
    compose.onNodeWithContentDescription(NEXT_LINE).assertIsDisplayed()
    send(LandscapeRemoteCommand.ACTIVATE)
    compose.runOnIdle { assertEquals(listOf(9_000L), seeks) }
    send(LandscapeRemoteCommand.CLEAR_SELECTION)
    compose.onNodeWithContentDescription(CURRENT_LINE).assertIsDisplayed()
    send(LandscapeRemoteCommand.ACTIVATE)
    compose.runOnIdle { assertEquals(1, playPauseCount) }

    compose.runOnIdle { controls.value = true }
    settle()
    compose.onNodeWithContentDescription("Previous track").performClick()
    compose.onNodeWithContentDescription("Play").performClick()
    compose.onNodeWithContentDescription("Next track").performClick()
    compose.runOnIdle {
      assertEquals(1, previousCount)
      assertEquals(2, playPauseCount)
      assertEquals(1, nextCount)
    }
    compose.onNodeWithContentDescription("Open settings").performClick()
    settle()
    compose.onNodeWithText("Settings", substring = false).assertIsDisplayed()
    compose.runOnIdle { assertEquals(AppDestination.SETTINGS, state.value.destination) }
    compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    settle()
    compose.runOnIdle { assertEquals(AppDestination.PLAYER, state.value.destination) }
    compose.onNodeWithContentDescription(CURRENT_LINE).assertIsDisplayed()
  }

  private fun mountPlayer() {
    compose.mainClock.autoAdvance = false
    compose.activityRule.scenario.onActivity {
      // Only this ephemeral test activity is rotated; the shipped manifest and
      // normal TV activity remain unlocked, covered by TvWindowPolicyDeviceTest.
      it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }
    compose.waitUntil(10_000) {
      val metrics = compose.activity.resources.displayMetrics
      metrics.widthPixels > metrics.heightPixels
    }
    compose.activityRule.scenario.onActivity { activity ->
      activity.setContent {
        val nativePlatform = rememberAndroidIcyUiPlatform()
        val platform = remember(nativePlatform) {
          object : IcyUiPlatform by nativePlatform {
            override val fixedFrameTimeNanos: Long = 0L
          }
        }
        CompositionLocalProvider(
          LocalIcyUiPlatform provides platform,
          LocalOptionalMixedModePresentation provides null,
        ) {
          Box(Modifier.widthIn(max = 960.dp).heightIn(max = 540.dp)
            .fillMaxWidth(if (compact.value) .66f else 1f)
            .fillMaxHeight(if (compact.value) .88f else 1f)
            .testTag("tv-release-player")) {
            IcyLyricsApp(
              state = state.value, isLandscape = true,
              onOpenNotificationAccess = {}, onRequestBluetoothPermission = {}, onPickTtml = {},
              onNavigate = { state.value = state.value.copy(destination = it) },
              onStepLandscape = { state.value = state.value.copy(landscapeMode = state.value.landscapeMode.step(it)) },
              onShowArtworkControls = {}, onPlayPause = { playPauseCount++ },
              onPrevious = { previousCount++ }, onNext = { nextCount++ }, onSeek = { seeks += it },
              onReload = {}, onGlobalTimingOffset = {}, onBluetoothTimingOffset = { _, _ -> },
              onRememberBluetoothOffsets = {}, onMixedMediaSide = {}, onBackgroundStyle = {},
              onBackgroundEnabled = {}, onKeepScreenAwake = {}, onUseLocalTtml = {},
              onRevealEnabled = {}, onSourceStrategy = {}, onDebugEnabled = {},
              onIcyDatabaseEnabled = {}, onAppleMusicEnabled = {}, onAppleMusicTokenSharingConsent = {},
              onConnectSpotify = {}, onCancelSpotifyAuthorization = {}, onDisconnectSpotify = {},
              onLrclibEnabled = {}, onShareDiagnostics = {}, onClearDiagnostics = {},
              onDeleteSavedLyrics = {}, onDismissMessage = {},
              landscapeRemoteCommands = commands,
              onLandscapeRemoteActivateWithoutSelection = { playPauseCount++ },
              requestInitialSettingsFocus = true, tvSettingsRemoteNavigationEnabled = true,
              tvLandscapeChrome = TvLandscapeChrome(
                overlayVisible = controls.value, scrubberFocused = false, focusedControlIndex = 1,
              ),
              onTvPerformanceMode = {}, onTvPerformanceBackground = {},
            )
          }
        }
      }
    }
    settle()
    compose.onNodeWithContentDescription(CURRENT_LINE).assertIsDisplayed()
  }

  private fun send(command: LandscapeRemoteCommand) {
    compose.runOnIdle { assertTrue(commands.tryEmit(command)) }
    // Below the three-second remote-selection timeout, including two commands.
    compose.mainClock.advanceTimeBy(300)
    compose.waitForIdle()
  }

  private fun settle() {
    compose.mainClock.advanceTimeBy(1_200)
    compose.waitForIdle()
  }

  private fun capture(name: String): Int {
    val bitmap = compose.onNodeWithTag("tv-release-player").captureToImage().asAndroidBitmap()
    assertTrue(bitmap.width > 0 && bitmap.height > 0)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    assertTrue("Player must draw non-black content", pixels.any { (it and 0x00ffffff) != 0 })
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val directory = File(context.getExternalFilesDir(null), "tv-release-player").apply { mkdirs() }
    File(directory, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return pixels.contentHashCode()
  }

  private companion object {
    const val TITLE = "Wrapped television title"
    const val CURRENT_LINE = "Current words keep their timing while this long lyric wraps inside the available space"
    const val NEXT_LINE = "Next words wait for the remote selection"

    fun fixtureState(): IcyLyricsUiState {
      fun line(start: Long, text: String): SyllableLyricLine {
        val words = text.split(' ')
        return SyllableLyricLine(VocalLine(start, start + 5_000,
          words.mapIndexed { index, word ->
            LyricToken(word, start + index * 5_000L / words.size, start + (index + 1) * 5_000L / words.size)
          }))
      }
      val artwork = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
        eraseColor(android.graphics.Color.rgb(48, 128, 210))
      }.asImageBitmap()
      return IcyLyricsUiState(
        notificationAccess = true,
        nowPlaying = NowPlayingSnapshot(
          packageName = "com.icy.lyrics.localfixture", title = TITLE, artist = "Local test artist",
          album = "Local test", durationMs = 20_000, positionMs = 6_250, playbackSpeed = 1f,
          playbackState = 2, artwork = artwork, capturedAtElapsedMs = SystemClock.elapsedRealtime(),
          rawMediaId = null, rawUri = null, extras = emptyMap(), availableActions = 0,
        ),
        settings = AppSettings(backgroundEnabled = false),
        lyrics = LyricsUiStatus.Ready(SyllableLyrics(lines = listOf(
          line(0, "Previous words have already passed"), line(4_000, CURRENT_LINE), line(9_000, NEXT_LINE),
        ))),
      )
    }
  }
}
