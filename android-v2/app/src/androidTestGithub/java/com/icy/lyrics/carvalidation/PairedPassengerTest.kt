package com.icy.lyrics.carvalidation

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icy.lyrics.androidauto.IcyLyricsCarActivity
import com.icy.lyrics.androidauto.passenger.LinkState
import com.icy.lyrics.androidauto.passenger.PassengerSession
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.parser.TtmlParser
import com.icy.lyrics.hasPhoneBluetoothPermission
import com.icy.lyrics.media.NowPlayingMapper
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.LyricsUiStatus
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in Bluetooth integration fixture for two already paired, dedicated
 * emulators. The other emulator runs the unchanged GitHub APK as a passenger.
 * Uses no notification access, account, network, audio or global media session.
 */
@RunWith(AndroidJUnit4::class)
class PairedPassengerTest {
  @Test
  @SuppressLint("MissingPermission")
  fun twoTimedTracksOnAViewOnlyLink() {
    assumeTrue(InstrumentationRegistry.getArguments().getString("icyPairedEmulator") == "true")
    check(Build.HARDWARE == "ranchu" && Build.MODEL.startsWith("sdk_gphone"))
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    check(app.hasPhoneBluetoothPermission())
    val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    val peer = adapter.bondedDevices.single()
    check(peer.name.startsWith("sdk_gphone"))
    val media = MediaSession(app, "IcyLocalPassengerTest")
    try {
      ActivityScenario.launch(IcyLyricsCarActivity::class.java).use { screen ->
        val states = MutableStateFlow(IcyLyricsUiState(notificationAccess = true))
        fun publish(stage: String, state: IcyLyricsUiState) {
          states.value = state
          InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("fixture", stage) })
        }
        val ready = CompletableDeferred<Unit>()
        val session = PassengerSession(peer) { status ->
          if (status is LinkState.Check) {
            screen.onActivity { owner ->
              owner.setContentView(Button(owner).apply {
                text = "Confirm matching code  ${status.code}"
                textSize = 24f
                gravity = Gravity.CENTER
                setOnClickListener {
                  isEnabled = false
                  text = "Waiting for passenger"
                  status.approval.complete(Unit)
                }
              })
            }
          }
          if (status == LinkState.Sharing) ready.complete(Unit)
        }
        fun song(number: Int, name: String, colour: Int, position: Long, playing: Boolean): IcyLyricsUiState {
          val image = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
          media.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "spotify:local:fixture:song$number")
            .putString(MediaMetadata.METADATA_KEY_TITLE, name)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Icy Lyrics test")
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, image)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 20000L).build())
          media.setPlaybackState(PlaybackState.Builder().setState(
            if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
            position, if (playing) 1f else 0f, SystemClock.elapsedRealtime(),
          ).build())
          val snapshot = requireNotNull(NowPlayingMapper.fromController(media.controller))
          val words = name.split(' ')
          val doc = TtmlParser.parse("""<tt timing="Word"><body>
            <p begin="0s" end="10s"><span begin="0s" end="4s">${words[0]} </span><span begin="4s" end="10s">${words[1]}</span></p>
            <p begin="10s" end="20s"><span begin="10s" end="14s">Drifting </span><span begin="14s" end="20s">away</span></p>
          </body></tt>""", snapshot.identity.exactStorageKey)
          check(doc is SyllableLyrics)
          return IcyLyricsUiState(true, nowPlaying = snapshot, lyrics = LyricsUiStatus.Ready(doc))
        }
        runBlocking {
          val job = launch(Dispatchers.IO) {
            try {
              session.share(adapter, states, null) { app.hasPhoneBluetoothPermission() }
            } catch (error: IOException) {
              // Closing a BluetoothSocket interrupts its blocking read with
              // IOException. A dropped link before test teardown must fail.
              if (isActive) throw error
            }
          }
          try {
            withTimeout(95_000) { ready.await() }
            val first = song(1, "Northern lights", Color.rgb(30, 128, 192), 2400L, false)
            publish("first", first)
            delay(9000)
            assertEquals(2400L, requireNotNull(media.controller.playbackState).position)
            val second = song(2, "Autumn leaves", Color.rgb(194, 73, 30), 5200L, false)
            // Deliberately expose a new title before the new words arrive.
            publish("loading", second.copy(lyrics = first.lyrics))
            delay(5000)
            publish("second", second)
            delay(7000)
            publish("playing", song(2, "Autumn leaves", Color.rgb(194, 73, 30), 12400L, true))
            delay(5000)
            assertTrue(job.isActive)
            publish("idle", IcyLyricsUiState(notificationAccess = true))
            delay(3500)
            assertTrue(job.isActive)
          } finally {
            job.cancel()
            session.close()
            job.join()
          }
        }
      }
    } finally {
      media.release()
    }
  }
}
