package com.icy.lyrics.androidauto

import android.content.Context
import android.graphics.Canvas
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icy.lyrics.R
import com.icy.lyrics.androidauto.passenger.PassengerShareService
import com.icy.lyrics.core.lyrics.model.LyricToken
import com.icy.lyrics.core.lyrics.model.SyllableLyricLine
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.model.VocalLine
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.LyricsUiStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update

/** This phone-only preview uses local sample text until a real session is available. */
@Composable
internal fun CarScreenPreview(state: IcyLyricsUiState, controls: CarControls, onClose: () -> Unit) {
  val live = state.notificationAccess && state.nowPlaying != null
  BoxWithConstraints(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
      .windowInsetsPadding(WindowInsets.safeDrawing),
  ) {
    val portrait = maxHeight > maxWidth
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        IcyText(if (live) "Car preview · Live playback" else "Car preview · Sample",
          color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        TextButton(onClick = onClose) { IcyText("Close") }
      }
      Box(if (portrait) Modifier.fillMaxWidth().aspectRatio(5f / 3f) else Modifier.weight(1f)) {
        if (live) CarScreen(state, controls) else SamplePlayer(state)
      }
      if (portrait) {
        IcyText(
          "Tap the edges to change views. Turn your phone sideways for a larger preview.",
          Modifier.fillMaxWidth().padding(20.dp),
          textAlign = TextAlign.Center,
          color = Color.White.copy(alpha = 0.78f),
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    }
  }
}

private const val STEP_MS = 4_000L

/** The car preview and the passenger test use the same silent, local song. */
internal class CarSample(context: Context) {
  private val document = run {
    val text = listOf(
      "Welcome to Icy Lyrics",
      "Follow each word as it lights up",
      "Tap a line to jump ahead",
      "Drag the wave to move through time",
      "Tap the left edge for album art",
      "Tap the right edge for lyrics",
      "Start a song in Spotify",
      "See your music come to life",
    )
    SyllableLyrics(lines = text.mapIndexed { line, phrase ->
      val words = phrase.split(' ')
      val start = line * STEP_MS
      SyllableLyricLine(VocalLine(start, start + STEP_MS, words.mapIndexed { index, word ->
        LyricToken(word, start + index * STEP_MS / words.size, start + (index + 1) * STEP_MS / words.size)
      }))
    })
  }
  private val duration = document.lines.size * STEP_MS
  val state = run {
    val artwork = createBitmap(384, 384)
    val canvas = Canvas(artwork)
    listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground).forEach { id ->
      ContextCompat.getDrawable(context, id)?.apply {
        setBounds(0, 0, artwork.width, artwork.height)
        draw(canvas)
      }
    }
    val song = NowPlayingSnapshot(
      packageName = context.packageName, title = "Icy Lyrics", artist = "Android Auto preview",
      album = null, artwork = artwork.asImageBitmap(), durationMs = duration, positionMs = 0,
      playbackSpeed = 1f, playbackState = PlaybackState.STATE_PLAYING,
      capturedAtElapsedMs = SystemClock.elapsedRealtime(), rawMediaId = null, rawUri = null,
      extras = emptyMap(), availableActions = 0,
    )
    MutableStateFlow(IcyLyricsUiState(
      notificationAccess = true, nowPlaying = song, lyrics = LyricsUiStatus.Ready(document),
    ))
  }
  private fun position() = state.value.nowPlaying!!.currentPositionMs(SystemClock.elapsedRealtime())
  private fun seek(ms: Long, toggle: Boolean = false) = state.update {
    val song = it.nowPlaying!!
    it.copy(nowPlaying = song.copy(
      positionMs = ms.coerceIn(0L, duration), capturedAtElapsedMs = SystemClock.elapsedRealtime(),
      playbackState = when {
        !toggle -> song.playbackState
        song.isPlaying -> PlaybackState.STATE_PAUSED
        else -> PlaybackState.STATE_PLAYING
      },
    ))
  }
  val transport = CarControls(
    playPause = { seek(position(), toggle = true) },
    previous = { seek((position() / STEP_MS - 1) * STEP_MS) },
    next = { seek(((position() / STEP_MS + 1) * STEP_MS) % duration) },
    seek = { seek(it) },
    reload = { seek(0L) },
  )

  suspend fun loop() {
    state.collectLatest { current ->
      if (current.nowPlaying?.isPlaying == true) {
        delay((duration - position()).coerceAtLeast(1L))
        seek(0L)
      }
    }
  }
}

@Composable
internal fun SamplePlayer(state: IcyLyricsUiState, preferences: CarDisplayPreferences? = null) {
  val context = LocalContext.current
  val shared = if (preferences != null) PassengerShareService.currentSample.collectAsStateWithLifecycle().value else null
  val sample = shared ?: remember { CarSample(context) }
  val current by sample.state.collectAsStateWithLifecycle()
  if (shared == null) LaunchedEffect(sample) { sample.loop() }
  val settings = if (shared == null) state.settings else state.settings.copy(
    globalTimingOffsetMs = 0, activeBluetoothTimingOffsetMs = null,
  )
  CarScreen(current.copy(settings = settings), sample.transport, preferences)
}
