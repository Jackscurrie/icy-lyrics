package com.icy.lyrics.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveTimingDeviceTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val buds = BluetoothRoute("buds", "Studio Buds", 8, BluetoothIdentityKind.ADDRESS_HASH)
  private val speaker = buds.copy(deviceKey = "room", displayName = "Living Room")
  private var state by mutableStateOf(IcyParityFixtures.state("settings"))
  private val writes = mutableListOf<Pair<String?, Int?>>()
  private var seeks = 0
  private val playbackTime = AtomicLong(0L)

  @Test fun playbackKeepsAdvancingDuringLivePreview() {
    show()
    adjust()
    compose.mainClock.autoAdvance = false
    compose.runOnUiThread {
      state = state.copy(nowPlaying = state.nowPlaying!!.copy(playbackState = 3, playbackSpeed = 1f))
    }
    settle()
    compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
    val slider = compose.onNodeWithContentDescription("Lyric timing")
    slider.performTouchInput {
      down(center)
      moveTo(Offset(width * 0.92f, centerY), 150)
    }
    settle()
    compose.onNodeWithContentDescription("We trace the colors as they glow").assertIsDisplayed()
    // No new media-session snapshot. The real frame loop must follow elapsed playback.
    playbackTime.set(3_500L)
    settle()
    compose.onNodeWithContentDescription("The northern sky is ours tonight").assertIsDisplayed()
    assertTrue(writes.isEmpty())
    slider.performTouchInput { up() }
    settle()
    assertEquals(1, writes.size)
    assertEquals(0, seeks)
  }

  @Test fun dragChangesTheRenderedLineBeforeReleaseAndNeverSeeks() {
    show()
    adjust()
    compose.onNodeWithContentDescription("The northern sky is ours tonight").assertIsDisplayed()
    val slider = compose.onNodeWithContentDescription("Lyric timing")
    slider.performTouchInput {
      down(center)
      moveTo(Offset(width * 0.92f, centerY), 150)
    }
    settle()
    compose.onNodeWithContentDescription("We trace the colors as they glow").assertIsDisplayed()
    assertTrue(writes.isEmpty())
    capture("drag")
    slider.performTouchInput { up() }
    settle()
    assertEquals(1, writes.size)
    assertEquals("buds", writes.single().first)
    assertTrue(writes.single().second!! > 2_600)
    assertEquals(0, seeks)
    compose.onNodeWithContentDescription("Use global timing").performClick()
    settle()
    compose.onNodeWithText("+80 ms").assertIsDisplayed()
    compose.onNodeWithContentDescription("The northern sky is ours tonight").assertIsDisplayed()
    assertEquals("buds" to null, writes.last())
  }

  @Test fun rapidStepsAndRouteChangesStayIndependentAndDoneRestoresThePlayer() {
    show(syllables = true)
    adjust()
    repeat(3) { compose.onNodeWithContentDescription("Lyrics 10 ms later").performClick() }
    compose.onNodeWithContentDescription("Lyrics 10 ms earlier").performClick()
    compose.onNodeWithText("+140 ms").assertIsDisplayed()
    assertEquals(listOf(130, 140, 150, 140), writes.map { it.second })
    capture("buds")
    compose.runOnIdle { state = state.copy(settings = state.settings.copy(
      activeBluetoothDevice = speaker, activeBluetoothTimingOffsetMs = -90,
    )) }
    compose.onNodeWithText("Living Room").assertIsDisplayed()
    compose.onNodeWithText("-90 ms").assertIsDisplayed()
    compose.onNodeWithContentDescription("Lyrics 10 ms earlier").performClick()
    assertEquals("room" to -100, writes.last())
    compose.runOnIdle { state = state.copy(settings = state.settings.copy(
      activeBluetoothDevice = null, activeBluetoothTimingOffsetMs = null,
    )) }
    compose.onNodeWithText("Global timing").assertIsDisplayed()
    compose.onNodeWithText("+80 ms").assertIsDisplayed()
    compose.onNodeWithContentDescription("Lyrics 10 ms later").performClick()
    assertEquals(null to 90, writes.last())
    compose.onNodeWithText("Done").performClick()
    settle()
    compose.onNodeWithContentDescription("Lyric timing").assertDoesNotExist()
    assertEquals(AppDestination.PLAYER, state.destination)
    assertEquals(0, seeks)
  }

  @Test fun explicitGlobalAdjustmentDoesNotOverwriteTheDeviceAndBackClosesThePanel() {
    show()
    val label = "Adjust global timing  ·  +80 ms"
    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
    compose.onNodeWithText(label).performClick()
    compose.onNodeWithText("Global preview").assertIsDisplayed()
    compose.onNodeWithContentDescription("Lyrics 10 ms earlier").performClick()
    assertEquals(null to 70, writes.single())
    assertEquals(120, state.settings.effectiveTimingOffsetMs)
    compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    compose.onNodeWithContentDescription("Lyric timing").assertDoesNotExist()
    assertEquals(AppDestination.PLAYER, state.destination)
  }

  @Test fun changingRouteDuringADragDoesNotSaveToTheNewOutput() {
    show()
    adjust()
    val slider = compose.onNodeWithContentDescription("Lyric timing")
    slider.performTouchInput {
      down(center)
      moveTo(Offset(width * 0.86f, centerY), 150)
    }
    compose.runOnIdle { state = state.copy(settings = state.settings.copy(
      activeBluetoothDevice = speaker, activeBluetoothTimingOffsetMs = -90,
    )) }
    settle()
    slider.performTouchInput { up() }
    settle()
    compose.onNodeWithText("-90 ms").assertIsDisplayed()
    assertTrue(writes.none { it.first == speaker.deviceKey })
  }

  private fun adjust() {
    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Adjust timing"))
    compose.onNodeWithText("Adjust timing").performClick()
    settle()
    compose.onNodeWithText("Studio Buds").assertIsDisplayed()
    compose.onNodeWithText("Glass & Northern Lights").assertIsDisplayed()
    compose.onNodeWithText("+120 ms").assertIsDisplayed()
  }

  private fun settle() {
    compose.mainClock.advanceTimeBy(1_000)
    compose.waitForIdle()
  }

  private fun capture(name: String) {
    if (InstrumentationRegistry.getArguments().getString("timingCapture") != "true") return
    val file = File(compose.activity.getExternalFilesDir(null), "timing-$name.png")
    val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun show(syllables: Boolean = false) {
    val fixture = IcyParityFixtures.state(if (syllables) "syllables" else "portrait")
    state = fixture.copy(
      destination = AppDestination.SETTINGS,
      settings = fixture.settings.copy(activeBluetoothDevice = buds, globalTimingOffsetMs = 80,
        activeBluetoothTimingOffsetMs = 120),
    )
    compose.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
    compose.setContent {
      val android = rememberAndroidIcyUiPlatform()
      val platform = remember(android) { object : IcyUiPlatform by android {
        override fun monotonicTimeMs() = playbackTime.get()
      } }
      CompositionLocalProvider(LocalIcyUiPlatform provides platform) {
        IcyLyricsApp(
          state = state, isLandscape = compose.activity.resources.displayMetrics.run { widthPixels > heightPixels },
          onNavigate = { state = state.copy(destination = it) },
          onGlobalTimingOffset = {
            writes.add(null to it)
            state = state.copy(settings = state.settings.copy(globalTimingOffsetMs = it))
          },
          onBluetoothTimingOffset = { device, ms ->
            writes.add(device.deviceKey to ms)
            if (device == state.settings.activeBluetoothDevice) {
              state = state.copy(settings = state.settings.copy(activeBluetoothTimingOffsetMs = ms))
            }
          },
          onOpenNotificationAccess = {}, onRequestBluetoothPermission = {}, onPickTtml = {},
          onStepLandscape = {}, onShowArtworkControls = {}, onPlayPause = {}, onPrevious = {},
          onNext = {}, onSeek = { seeks++ }, onReload = {}, onRememberBluetoothOffsets = {},
          onMixedMediaSide = {}, onBackgroundStyle = {}, onBackgroundEnabled = {}, onKeepScreenAwake = {},
          onUseLocalTtml = {}, onRevealEnabled = {}, onSourceStrategy = {}, onDebugEnabled = {},
          onIcyDatabaseEnabled = {}, onAppleMusicEnabled = {}, onAppleMusicTokenSharingConsent = {},
          onConnectSpotify = {}, onCancelSpotifyAuthorization = {}, onDisconnectSpotify = {},
          onLrclibEnabled = {}, onShareDiagnostics = {}, onClearDiagnostics = {}, onDeleteSavedLyrics = {},
          onDismissMessage = {},
        )
      }
    }
    settle()
  }
}
