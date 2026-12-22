package com.icy.lyrics.androidauto

import android.graphics.Bitmap
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.car.app.connection.CarConnection
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.MutableLiveData
import com.icy.lyrics.IcyLyricsApplication
import com.icy.lyrics.controller.AndroidMobileBackend
import com.icy.lyrics.androidauto.passenger.PassengerProtocol
import com.icy.lyrics.androidauto.passenger.PassengerSource
import com.icy.lyrics.core.lyrics.model.LyricToken
import com.icy.lyrics.core.lyrics.model.SyllableLyricLine
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.model.VocalLine
import com.icy.lyrics.core.lyrics.parser.TtmlParser
import com.icy.lyrics.media.NowPlayingMapper
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.AppDestination
import com.icy.lyrics.ui.AppSettings
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.IcyUiPlatform
import com.icy.lyrics.ui.LandscapeMode
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.LyricsUiStatus
import com.icy.lyrics.ui.MixedMediaSide
import com.icy.lyrics.ui.icyColors
import com.icy.lyrics.ui.rememberAndroidIcyUiPlatform
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real car UI and artist/word layout with a silent, synthetic song. No Spotify commands. */
@RunWith(AndroidJUnit4::class)
class CarPlayerDeviceTest {
  @get:Rule val compose = createAndroidComposeRule<IcyLyricsCarActivity>()
  private val state = mutableStateOf(track())
  private val viewport = mutableStateOf(800 to 480)
  private val actions = mutableListOf<String>()
  private val seeks = mutableListOf<Long>()
  private val controls = CarControls(
    { actions += "play" }, { actions += "previous" }, { actions += "next" },
    { seeks += it }, { actions += "reload" },
  )
  private val slider = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

  @Test
  fun edgeTapsUseAllFourModesAndKeepPhoneNavigationIndependent() {
    mount()
    val images = mutableSetOf<Int>()
    compose.onNodeWithContentDescription(CURRENT).assertIsDisplayed()
    compose.onNodeWithText(TITLE).assertIsDisplayed()
    images += capture("mixed")
    tap("Next fullscreen mode")
    compose.onNodeWithContentDescription(CURRENT).assertIsDisplayed()
    compose.onNodeWithText(TITLE).assertDoesNotExist()
    compose.onNodeWithContentDescription("Album artwork").assertDoesNotExist()
    compose.onNodeWithContentDescription("Last fullscreen mode").assertExists()
    images += capture("lyrics")
    compose.runOnIdle { state.value = state.value.copy(nowPlaying = state.value.nowPlaying!!.copy(positionMs = 7_500)) }
    settle()
    assertNotEquals("Timed words must advance inside a single line", images.last(), capture("lyrics-later"))
    tap("Previous fullscreen mode")
    tap("Previous fullscreen mode")
    compose.onNodeWithText(TITLE).assertIsDisplayed()
    compose.onNodeWithContentDescription(CURRENT).assertDoesNotExist()
    images += capture("titles")
    tap("Previous fullscreen mode")
    compose.onNodeWithText(TITLE).assertDoesNotExist()
    compose.onNodeWithContentDescription("First fullscreen mode").assertExists()
    images += capture("artwork")
    assertEquals(4, images.size)
    compose.onNodeWithTag("screen").performTouchInput { click(center) }
    settle()
    compose.onNode(slider).assertIsDisplayed()
    compose.mainClock.advanceTimeBy(3_200)
    compose.onNode(slider).assertDoesNotExist()
    assertTrue(seeks.isEmpty() && actions.isEmpty())
    assertEquals(AppDestination.SETTINGS, state.value.destination)
    assertEquals(LandscapeMode.ARTWORK_ONLY, state.value.landscapeMode)
  }

  @Test
  fun fullLyricsZoomKeepsTheActiveWordsClearOfBothNavigationEdges() {
    val text = "Drag the wave to move through time"
    state.value = track(text)
    viewport.value = 915 to 460
    mount()
    tap("Next fullscreen mode")
    compose.onNodeWithContentDescription(text).assertIsDisplayed()
    val bitmap = compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
    val margin = bitmap.width / 20
    var visiblePixels = 0
    for (y in bitmap.height / 4 until bitmap.height * 3 / 4) {
      for (x in 0 until bitmap.width) {
        if (android.graphics.Color.red(bitmap.getPixel(x, y)) < 72) continue
        visiblePixels++
        if (x < margin || x >= bitmap.width - margin) {
          throw AssertionError("Active word reached a navigation edge at ($x, $y) in ${bitmap.width}px")
        }
      }
    }
    assertTrue("Active words must still be visible", visiblePixels > 100)
    capture("lyrics-wrapped")
    compose.onNodeWithTag("screen").performTouchInput { click(center) }
    settle()
    assertEquals(listOf(5_000L), seeks)
  }

  @Test
  fun transportAndTimelineWorkOnBothSidesIncludingTheOuterEdge() {
    mount()
    for (side in MixedMediaSide.entries) {
      compose.runOnIdle { state.value = state.value.copy(settings = state.value.settings.copy(mixedMediaSide = side)) }
      settle()
      val timeline = compose.onNode(slider).fetchSemanticsNode().boundsInRoot
      val lyrics = compose.onNodeWithContentDescription(CURRENT).fetchSemanticsNode().boundsInRoot
      assertTrue(
        "Timeline $timeline must stay on the $side of lyrics $lyrics",
        if (side == MixedMediaSide.LEFT) timeline.right <= lyrics.left + 1 else timeline.left >= lyrics.right - 1,
      )
      tap("Previous track")
      tap("Play")
      tap("Next track")
      compose.onNode(slider).performTouchInput {
        click(percentOffset(if (side == MixedMediaSide.LEFT) 0.05f else 0.95f, 0.5f))
      }
      settle()
      compose.onNodeWithText(TITLE).assertIsDisplayed()
      assertTrue(if (side == MixedMediaSide.LEFT) seeks.last() < 2_500 else seeks.last() > 17_500)
    }
    assertEquals(2, seeks.size)
    assertEquals(List(2) { listOf("previous", "play", "next") }.flatten(), actions)
    tap("Next fullscreen mode")
    tap("Open settings")
    compose.onNodeWithText("Car display").assertIsDisplayed()
    compose.onNodeWithText("Move controls to the left").performClick()
    settle()
    compose.onNodeWithText(TITLE).assertIsDisplayed()
    assertEquals(MixedMediaSide.RIGHT, state.value.settings.mixedMediaSide)
    val moved = compose.onNode(slider).fetchSemanticsNode().boundsInRoot
    assertTrue(moved.right <= compose.onNodeWithContentDescription(CURRENT).fetchSemanticsNode().boundsInRoot.left + 1)
  }

  @Test
  fun mediaSessionCallbacksApplyPlaybackSeekAndTrackChangesToThePlayer() {
    // Use this instrumentation's own token only. No global playback registration,
    // notification access, external app or Spotify account is needed.
    val session = MediaSession(compose.activity, "IcyLyricsCarTest")
    val controller = session.controller
    val sender = PassengerSource(true)
    var guestRevision = 0
    var guestScene: PassengerProtocol.Scene? = null
    var guestClock: PassengerProtocol.Clock? = null
    fun update(positionMs: Long, playing: Boolean) {
      session.setPlaybackState(PlaybackState.Builder().setState(
        if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
        positionMs, if (playing) 1f else 0f, SystemClock.elapsedRealtime(),
      ).build())
      val snapshot = requireNotNull(NowPlayingMapper.fromController(controller))
      val id = snapshot.identity.exactStorageKey
      val firstWord = if (snapshot.title == "Test song 2") "Winter" else "Morning"
      val document = TtmlParser.parse(
        """<tt timing="Word"><body>
          <p begin="0s" end="10s"><span begin="0s" end="4s">$firstWord </span><span begin="4s" end="10s">sun</span></p>
          <p begin="10s" end="20s"><span begin="10s" end="14s">Evening </span><span begin="14s" end="20s">stars</span></p>
        </body></tt>""", id,
      )
      assertTrue(document is SyllableLyrics)
      val frame = state.value.copy(nowPlaying = snapshot, lyrics = LyricsUiStatus.Ready(document))
      val changed = sender.update(frame)
      val packet = ByteArrayOutputStream()
      DataOutputStream(packet).use { out ->
        PassengerProtocol.writeScene(out, sender.revision, if (changed) sender.scene() else null)
        PassengerProtocol.writeClock(out, sender.clock(SystemClock.elapsedRealtime()))
      }
      DataInputStream(ByteArrayInputStream(packet.toByteArray())).use { input ->
        val (id, scene) = PassengerProtocol.readScene(input, guestRevision)
        guestRevision = id
        if (scene != null) guestScene = scene
        guestClock = PassengerProtocol.readClock(input)
        assertEquals(0, input.available())
      }
      state.value = frame
    }
    fun assertGuest(revision: Int, title: String, first: String) = compose.runOnIdle {
      val scene = requireNotNull(guestScene)
      val doc = scene.document as SyllableLyrics
      assertEquals(revision, guestRevision)
      assertEquals(title, scene.title)
      assertEquals(null, doc.metadata.trackUri)
      assertEquals(first, doc.lines.first().lead.tokens.first().text.trim())
      assertEquals(4_000L, doc.lines.first().lead.tokens[1].startMs)
      assertEquals(state.value.nowPlaying!!.isPlaying, guestClock!!.playing)
      if (!guestClock!!.playing) assertEquals(state.value.nowPlaying!!.positionMs, guestClock!!.positionMs)
    }
    fun changeTrack(number: Int) {
      session.setMetadata(MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "spotify:local:test:song$number")
        .putString(MediaMetadata.METADATA_KEY_TITLE, "Test song $number")
        .putString(MediaMetadata.METADATA_KEY_ARTIST, "Local session")
        .putLong(MediaMetadata.METADATA_KEY_DURATION, 20_000L).build())
      update(1_000L, false)
    }
    try {
      compose.activityRule.scenario.onActivity {
        session.setCallback(object : MediaSession.Callback() {
          override fun onPlay() = update(1_000L, true)
          override fun onPause() = update(1_000L, false)
          override fun onSeekTo(pos: Long) = update(pos, false)
          override fun onSkipToNext() = changeTrack(2)
          override fun onSkipToPrevious() = changeTrack(1)
        })
        changeTrack(1)
      }
      val transport = controller.transportControls
      mount(CarControls(
        { if (state.value.nowPlaying!!.isPlaying) transport.pause() else transport.play() },
        transport::skipToPrevious, transport::skipToNext, transport::seekTo, {},
      ))
      compose.onNodeWithText("Test song 1").assertIsDisplayed()
      compose.onNodeWithContentDescription("Morning sun").assertIsDisplayed()
      assertGuest(1, "Test song 1", "Morning")
      tap("Play")
      compose.waitUntil(5_000L) { state.value.nowPlaying!!.isPlaying }
      // MediaSession callbacks can arrive after tap() has advanced our paused
      // Compose clock. Pump the updated button before the next physical tap.
      settle()
      compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
      assertGuest(1, "Test song 1", "Morning")
      tap("Pause")
      compose.waitUntil(5_000L) { !state.value.nowPlaying!!.isPlaying }
      settle()
      compose.onNodeWithContentDescription("Play").assertIsDisplayed()
      assertGuest(1, "Test song 1", "Morning")
      compose.onNode(slider).performTouchInput { click(percentOffset(0.75f, 0.5f)) }
      compose.waitUntil(5_000L) { state.value.nowPlaying!!.positionMs > 10_000 }
      settle()
      compose.onNodeWithContentDescription("Evening stars").assertIsDisplayed()
      assertGuest(1, "Test song 1", "Morning")
      tap("Next track")
      compose.waitUntil(5_000L) { state.value.nowPlaying?.title == "Test song 2" }
      settle()
      compose.onNodeWithText("Test song 2").assertIsDisplayed()
      compose.onNodeWithContentDescription("Winter sun").assertIsDisplayed()
      assertGuest(2, "Test song 2", "Winter")
      tap("Previous track")
      compose.waitUntil(5_000L) { state.value.nowPlaying?.title == "Test song 1" }
      settle()
      compose.onNodeWithText("Test song 1").assertIsDisplayed()
      assertGuest(3, "Test song 1", "Morning")
    } finally {
      session.release()
    }
  }

  @Test
  fun parkedSampleDoesNotSendTransportCommandsAndYieldsToLivePlayback() {
    mount()
    val song = state.value
    compose.runOnIdle { state.value = IcyLyricsUiState() }
    settle()
    compose.onNodeWithText("Try sample lyrics").performClick()
    settle()
    compose.onNodeWithText("Android Auto preview").assertIsDisplayed()
    tap("Next track")
    tap("Pause")
    compose.onNodeWithContentDescription("Play").assertIsDisplayed()
    tap("Next fullscreen mode")
    compose.onNodeWithText("Android Auto preview").assertDoesNotExist()
    assertTrue(actions.isEmpty() && seeks.isEmpty())
    compose.runOnIdle { state.value = song }
    settle()
    compose.onNodeWithText(TITLE).assertIsDisplayed()
    compose.onNodeWithContentDescription(CURRENT).assertIsDisplayed()
    compose.runOnIdle { state.value = IcyLyricsUiState(notificationAccess = true) }
    settle()
    compose.onNodeWithText("Try sample lyrics").assertIsDisplayed()
    compose.onNodeWithText("Android Auto preview").assertDoesNotExist()
  }

  @Test
  fun permissionAndTrackWaitStatesRecoverWithoutRelaunchAndFitCompactScreens() {
    mount()
    val song = state.value
    compose.runOnIdle { state.value = IcyLyricsUiState() }
    settle()
    compose.onNodeWithText("Open Icy Lyrics on your phone and allow notification access.").assertIsDisplayed()
    compose.runOnIdle { state.value = IcyLyricsUiState(notificationAccess = true) }
    settle()
    compose.onNodeWithText("Play a song in Spotify to see lyrics here.").assertIsDisplayed()
    compose.runOnIdle { state.value = song }
    for (size in listOf(800 to 336, 1280 to 400, 440 to 720, 560 to 286)) {
      compose.runOnIdle { viewport.value = size }
      settle()
      compose.onNodeWithText(TITLE).assertIsDisplayed()
      listOf("Previous track", "Play", "Next track", "Album artwork", CURRENT).forEach {
        compose.onNodeWithContentDescription(it).assertIsDisplayed()
      }
      val art = compose.onNodeWithContentDescription("Album artwork").fetchSemanticsNode().boundsInRoot
      val title = compose.onNodeWithText(TITLE).fetchSemanticsNode().boundsInRoot
      val play = compose.onNodeWithContentDescription("Play").fetchSemanticsNode().boundsInRoot
      val scrub = compose.onNode(slider).fetchSemanticsNode().boundsInRoot
      assertTrue(art.height > 0 && art.bottom <= title.top && title.bottom <= play.top && play.bottom <= scrub.top)
      capture("mixed-${size.first}-${size.second}")
    }
  }

  @Test
  fun parkedMenuAdjustsOnlyTheSelectedCarAndLosesItsOverrideOnDisconnect() {
    val app = compose.activity.application as IcyLyricsApplication
    val file = "car-ui-test-" + UUID.randomUUID()
    val scope = CoroutineScope(Dispatchers.Main.immediate)
    val connection = MutableLiveData(CarConnection.CONNECTION_TYPE_PROJECTION)
    val backend = CarTimingBackend(
      AndroidMobileBackend(app.container.services), scope,
      CarProfileStore(app.getSharedPreferences(file, Context.MODE_PRIVATE)), connection, MutableStateFlow(false),
    ) { flowOf(emptyList()) }
    try {
      compose.runOnUiThread {
        backend.save(CarProfile("one", "Pioneer", offsetMs = 80))
        backend.save(CarProfile("two", "Mach-E", offsetMs = -50))
      }
      mount(timing = backend)
      tap("Next fullscreen mode")
      tap("Open settings")
      compose.onNodeWithText("Use Pioneer this trip").performScrollTo().performClick()
      settle()
      compose.onNodeWithText("Adjust car timing").performScrollTo().performClick()
      settle()
      compose.onNodeWithText("Android Auto · Pioneer").assertIsDisplayed()
      compose.onNodeWithContentDescription(CURRENT).assertIsDisplayed()
      compose.onNodeWithContentDescription("Lyrics 10 ms later").performScrollTo().performClick()
      settle()
      compose.onNodeWithText("+90 ms").assertIsDisplayed()
      capture("timing")
      val selected = backend.selection.value
      assertEquals(listOf(90, -50), selected.profiles.map { it.offsetMs })
      val settings = state.value.settings.copy(
        rememberBluetoothOffsets = false, activeBluetoothDevice = selected.active?.route,
        activeBluetoothTimingOffsetMs = selected.active?.offsetMs,
      )
      assertEquals(90, settings.effectiveTimingOffsetMs)
      assertEquals("car:one", settings.timingTarget(permission = false)?.deviceKey)
      compose.runOnIdle { connection.value = CarConnection.CONNECTION_TYPE_NOT_CONNECTED }
      settle()
      compose.onNodeWithContentDescription("Lyric timing").assertDoesNotExist()
      assertEquals(null, backend.selection.value.manualId)
      assertTrue(seeks.isEmpty() && actions.isEmpty())
    } finally {
      compose.runOnUiThread { scope.cancel() }
      app.deleteSharedPreferences(file)
    }
  }

  private fun mount(transport: CarControls = controls, timing: CarTimingBackend? = null) {
    compose.mainClock.autoAdvance = false
    compose.activityRule.scenario.onActivity { activity ->
      activity.setContent {
        val native = rememberAndroidIcyUiPlatform()
        val platform = remember(native) {
          object : IcyUiPlatform by native {
            override val fixedFrameTimeNanos: Long = 0L
            override val insetLandscapeContent: Boolean = false
          }
        }
        val (width, height) = viewport.value
        val metrics = activity.resources.displayMetrics
        val density = minOf(metrics.widthPixels.toFloat() / width, metrics.heightPixels.toFloat() / height)
        CompositionLocalProvider(LocalIcyUiPlatform provides platform, LocalDensity provides Density(density)) {
          MaterialTheme(colorScheme = icyColors()) {
            Box(Modifier.fillMaxSize()) {
              Surface(Modifier.size(width.dp, height.dp).testTag("screen"), contentColor = Color.White) {
                CarScreen(state.value, transport, timing = timing)
              }
            }
          }
        }
      }
    }
    settle()
  }

  private fun tap(description: String) {
    compose.onNodeWithContentDescription(description).performTouchInput { click(center) }
    settle()
  }

  private fun settle() {
    compose.mainClock.advanceTimeBy(850)
    compose.waitForIdle()
  }

  private fun capture(name: String): Int {
    val bitmap = compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val dir = File(compose.activity.getExternalFilesDir(null), "car-validation").apply { mkdirs() }
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return pixels.contentHashCode()
  }

  internal companion object {
    const val TITLE = "Northern Lights (Live from the Observatory)"
    const val CURRENT = "One bright star above the ice"

    fun track(current: String = CURRENT): IcyLyricsUiState {
      fun line(start: Long, text: String): SyllableLyricLine {
        val words = text.split(' ')
        return SyllableLyricLine(VocalLine(start, start + 5_000, words.mapIndexed { i, word ->
          LyricToken(word, start + i * 5_000 / words.size, start + (i + 1) * 5_000 / words.size)
        }))
      }
      val artwork = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
        eraseColor(android.graphics.Color.rgb(42, 112, 154))
      }.asImageBitmap()
      return IcyLyricsUiState(
        notificationAccess = true, destination = AppDestination.SETTINGS, landscapeMode = LandscapeMode.ARTWORK_ONLY,
        nowPlaying = NowPlayingSnapshot(
          packageName = "com.icy.lyrics.localfixture", title = TITLE, artist = "Test artist", album = "Test",
          durationMs = 20_000, positionMs = 5_500, playbackSpeed = 1f, playbackState = 2,
          capturedAtElapsedMs = SystemClock.elapsedRealtime(), artwork = artwork, rawMediaId = null,
          rawUri = null, extras = emptyMap(), availableActions = 0,
        ),
        settings = AppSettings(backgroundEnabled = false),
        lyrics = LyricsUiStatus.Ready(SyllableLyrics(lines = listOf(
          line(0, "The sky turns blue"), line(5_000, current), line(10_000, "A trail of silver light"),
          line(15_000, "A glow across the snow"),
        ))),
      )
    }
  }
}
