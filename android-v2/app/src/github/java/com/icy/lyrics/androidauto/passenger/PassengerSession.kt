package com.icy.lyrics.androidauto.passenger

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import com.icy.lyrics.androidauto.CarControls
import com.icy.lyrics.androidauto.currentCarLyrics
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Action
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Clock
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Request
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Scene
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Status
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.AppSettings
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.LyricsUiStatus
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface LinkState {
  data object Idle : LinkState
  data object Connecting : LinkState
  data class Check(val code: Int, val approval: CompletableDeferred<Unit>) : LinkState
  data object Sharing : LinkState
  data class Viewing(val state: IcyLyricsUiState?, val controls: Boolean) : LinkState
  data class Ended(val message: String) : LinkState
}

private val CHANNEL_ID = UUID.fromString("df23789e-7b90-471b-8e69-5274ae2b4913")
private const val TIMEOUT_MS = 15_000L
private const val SETUP_MS = 90_000L
private const val SYNC_MS = 2_000L

/** One secure RFCOMM connection, never discoverable. The other device must
 * already be bonded and explicitly selected, even on the listening phone. */
@SuppressLint("MissingPermission") // Checked at the UI and service entry points. Revocation terminates the link.
internal class PassengerSession(
  private val peer: BluetoothDevice,
  private val update: (LinkState) -> Unit,
) : Closeable {
  private val deadline = AtomicLong()
  private val approval = CompletableDeferred<Unit>()
  private val commands = Channel<Request>(capacity = 1)
  private var resource: Closeable? = null
  @Volatile private var closed = false
  @Volatile private var revision = 0

  fun send(action: Action, position: Long = 0) {
    commands.trySend(Request(revision, action, position.coerceIn(0L, PassengerProtocol.MAX_TIME)))
  }

  @Synchronized private fun <T : Closeable> track(current: T): T {
    if (closed) {
      current.close()
      throw IOException()
    }
    resource = current
    return current
  }

  @Synchronized override fun close() {
    if (closed) return
    closed = true
    commands.close()
    approval.cancel()
    try { resource?.close() } catch (_: IOException) { /* Already disconnected. */ }
    resource = null
  }

  private fun heartbeat(timeout: Long = TIMEOUT_MS) = deadline.set(SystemClock.elapsedRealtime() + timeout)

  // Keep observing the other end while the two users compare the code.
  // Cancelling on one phone must exit the prompt on the other immediately.
  private suspend fun confirm(input: DataInputStream, output: DataOutputStream, code: Int) {
    heartbeat(SETUP_MS)
    update(LinkState.Check(code, approval))
    while (currentCoroutineContext().isActive && !closed) {
      val local = approval.isCompleted && !approval.isCancelled
      output.writeBoolean(local)
      output.flush()
      val remote = input.readBoolean()
      if (local && remote) {
        heartbeat()
        return
      }
      delay(250)
    }
    throw IOException()
  }

  private suspend fun connection(block: suspend () -> Unit) = coroutineScope {
    heartbeat(SETUP_MS)
    // A coroutine timeout alone cannot interrupt Bluetooth accept/connect/read.
    // Close the active handle on cancellation as well as on a stalled peer.
    val watchdog = launch(Dispatchers.IO) {
      try {
        while (isActive && !closed && SystemClock.elapsedRealtime() < deadline.get()) delay(500)
      } finally {
        close()
      }
    }
    try {
      withContext(Dispatchers.IO) {
        check(peer.bondState == BluetoothDevice.BOND_BONDED)
        block()
      }
    } finally {
      watchdog.cancel()
      close()
    }
  }

  suspend fun share(
    adapter: BluetoothAdapter,
    states: StateFlow<IcyLyricsUiState>,
    transport: CarControls?,
    access: () -> Boolean,
  ) = connection {
    val socket = track(adapter.listenUsingRfcommWithServiceRecord("Icy Lyrics passenger", CHANNEL_ID)).use { server ->
      var connected: BluetoothSocket
      while (true) {
        connected = server.accept()
        if (connected.remoteDevice == peer) break
        connected.close()
      }
      track(connected)
    }
    val input = DataInputStream(socket.inputStream.buffered())
    val output = DataOutputStream(socket.outputStream.buffered())
    val code = 1000 + SecureRandom().nextInt(9000)
    PassengerProtocol.hello(output, code)
    require(PassengerProtocol.readHello(input) == code)
    confirm(input, output, code)
    check(!closed)
    update(LinkState.Sharing)
    stream(input, output, states, transport, access)
  }

  // Exactly one writer. A phone event wakes it even if the passenger never
  // touches the player. Conflation prevents queuing obsolete song positions.
  private suspend fun stream(
    input: DataInputStream,
    output: DataOutputStream,
    states: StateFlow<IcyLyricsUiState>,
    transport: CarControls?,
    access: () -> Boolean,
  ) = coroutineScope {
    val requests = Channel<Request>(1)
    val changes = Channel<Unit>(Channel.CONFLATED)
    val source = PassengerSource(transport != null)
    var lastAction = 0L
    launch {
      while (isActive && !closed) {
        val request = PassengerProtocol.readRequest(input)
        heartbeat()
        requests.send(request)
        delay(45)
      }
    }
    launch { states.collect { changes.trySend(Unit) } }
    try {
      while (isActive && !closed) {
        val request = select<Request?> {
          requests.onReceive { it }
          changes.onReceive { null }
        }
        if (!access()) throw SecurityException()
        val state = states.value
        var changed = source.update(state)
        val now = SystemClock.elapsedRealtime()
        if (request != null && transport != null && now - lastAction >= 250 &&
          request.permitted(true, source.revision, state.nowPlaying?.durationMs) && source.hasSong) {
          withContext(Dispatchers.Main.immediate) {
            if (!closed && states.value.nowPlaying?.identity == state.nowPlaying?.identity) {
              when (request.action) {
                Action.POLL -> Unit
                Action.TOGGLE -> transport.playPause()
                Action.PREVIOUS -> transport.previous()
                Action.NEXT -> transport.next()
                Action.SEEK -> transport.seek(request.seekMs)
              }
            }
          }
          lastAction = now
          changed = source.update(states.value) || changed
        }
        // A response to a periodic poll is the only round trip used to
        // estimate latency. Unsolicited changes and controls are independent.
        output.writeBoolean(request?.action == Action.POLL)
        PassengerProtocol.writeScene(output, source.revision, if (changed) source.scene() else null)
        PassengerProtocol.writeClock(output, source.clock(SystemClock.elapsedRealtime()))
      }
    } finally {
      close()
      coroutineContext.cancelChildren()
    }
  }

  suspend fun join() = connection {
    val socket = track(peer.createRfcommSocketToServiceRecord(CHANNEL_ID))
    socket.connect()
    val input = DataInputStream(socket.inputStream.buffered())
    val output = DataOutputStream(socket.outputStream.buffered())
    val code = PassengerProtocol.readHello(input)
    PassengerProtocol.hello(output, code)
    confirm(input, output, code)
    receive(input, output)
  }

  private suspend fun receive(input: DataInputStream, output: DataOutputStream) = coroutineScope {
    val poll = AtomicLong(0)
    launch {
      try {
        while (isActive && !closed) {
          if (poll.compareAndSet(0, SystemClock.elapsedRealtime())) {
            PassengerProtocol.request(output, Request(revision))
          }
          val pending = withTimeoutOrNull(SYNC_MS) { commands.receiveCatching().getOrNull() }
          if (pending != null && pending.revision == revision) PassengerProtocol.request(output, pending)
        }
      } finally {
        close()
      }
    }
    var allow = false
    var state: IcyLyricsUiState? = null
    val latency = PassengerLatency()
    try {
      while (isActive && !closed) {
        val isReply = input.readBoolean()
        val (id, scene) = PassengerProtocol.readScene(input, revision)
        val clock = PassengerProtocol.readClock(input)
        val receivedAt = SystemClock.elapsedRealtime()
        heartbeat()
        if (isReply) {
          val sentAt = poll.getAndSet(0)
          if (scene == null && sentAt > 0) latency.record(receivedAt - sentAt)
        }
        if (scene != null) {
          revision = id
          allow = scene.controls
          state = scene.toPlayer()
        }
        state = state?.withClock(clock, receivedAt, latency.oneWay)
        update(LinkState.Viewing(state, allow))
      }
    } finally {
      close()
    }
  }
}

/** Use the median of the last five short round trips. A single slow frame
 * must not move all subsequent words ahead of the audio. */
internal class PassengerLatency {
  private val samples = ArrayDeque<Long>()
  val oneWay: Long get() = if (samples.isEmpty()) 0 else samples.sorted()[samples.size / 2] / 2

  fun record(roundTripMs: Long) {
    if (roundTripMs !in 0..400) return
    if (samples.size == 5) samples.removeFirst()
    samples.addLast(roundTripMs)
  }
}

/** Keeps an updated clock sample even when the scene is unchanged. */
internal class PassengerSource(private val controls: Boolean) {
  private var latest: NowPlayingSnapshot? = null
  private var status: LyricsUiStatus = LyricsUiStatus.Idle
  private var offset = 0
  private var artworkGeneration: Int? = null
  var revision = 0
    private set
  val hasSong get() = latest != null

  fun update(state: IcyLyricsUiState): Boolean {
    val song = state.nowPlaying.takeIf { state.notificationAccess }
    val lyrics = if (song == null) LyricsUiStatus.Idle else state.currentCarLyrics()
    val artId = song?.artwork?.asAndroidBitmap()?.generationId
    val changed = revision == 0 || song?.identity != latest?.identity || lyrics != status ||
      artId != artworkGeneration
    offset = state.settings.effectiveTimingOffsetMs
    latest = song
    status = lyrics
    artworkGeneration = artId
    if (changed) revision++
    return changed
  }

  fun scene(): Scene {
    val song = latest
    val content = when {
      song == null -> Status.WAITING
      status is LyricsUiStatus.Ready -> Status.READY
      status is LyricsUiStatus.Failed -> Status.FAILED
      status is LyricsUiStatus.Empty -> Status.EMPTY
      else -> Status.LOADING
    }
    return Scene(
      song?.displayTitle.orEmpty(), song?.displayArtist.orEmpty(), song?.durationMs, content,
      (status as? LyricsUiStatus.Ready)?.document, song?.artwork?.jpeg(), controls,
    )
  }

  fun clock(now: Long): Clock {
    val song = latest ?: return Clock(0, false, 0f, 0)
    return Clock(song.currentPositionMs(now), song.isPlaying, song.effectivePlaybackSpeed, offset)
  }
}

private fun ImageBitmap.jpeg(): ByteArray? = try {
  val ratio = minOf(1f, 384f / maxOf(width, height))
  val small = asAndroidBitmap().scale((width * ratio).toInt().coerceAtLeast(1), (height * ratio).toInt().coerceAtLeast(1))
  val out = ByteArrayOutputStream()
  if (small.compress(Bitmap.CompressFormat.JPEG, 82, out)) out.toByteArray() else null
} catch (_: RuntimeException) {
  null // A released cover should never interrupt the lyrics.
}

private fun ByteArray.cover(): ImageBitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(this, 0, size, bounds)
  if (bounds.outMimeType != "image/jpeg" || bounds.outWidth !in 1..384 || bounds.outHeight !in 1..384) return null
  return BitmapFactory.decodeByteArray(this, 0, size)?.asImageBitmap()
}

private fun Scene.toPlayer(): IcyLyricsUiState? {
  if (status == Status.WAITING) return null
  return IcyLyricsUiState(
    notificationAccess = true,
    nowPlaying = NowPlayingSnapshot(
      packageName = "passenger", title = title, artist = artist, album = null,
      durationMs = duration, positionMs = 0, playbackSpeed = 1f, playbackState = PlaybackState.STATE_PAUSED,
      artwork = art?.cover(), capturedAtElapsedMs = 0, rawMediaId = null, rawUri = null,
      extras = emptyMap(), availableActions = 0,
    ),
    lyrics = when (status) {
      Status.READY -> LyricsUiStatus.Ready(requireNotNull(document))
      Status.EMPTY -> LyricsUiStatus.Empty("No lyrics for this song.")
      Status.FAILED -> LyricsUiStatus.Failed("The other phone couldn’t load lyrics.")
      Status.TOO_LARGE -> LyricsUiStatus.Empty("This song is too large to share.")
      else -> LyricsUiStatus.Loading()
    },
  )
}

private fun IcyLyricsUiState.withClock(clock: Clock, arrival: Long, oneWay: Long): IcyLyricsUiState {
  val song = requireNotNull(nowPlaying)
  return copy(
    nowPlaying = song.copy(
      playbackState = if (clock.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
      playbackSpeed = clock.speed,
      positionMs = clock.atArrival(oneWay, song.durationMs),
      capturedAtElapsedMs = arrival,
    ),
    settings = AppSettings(globalTimingOffsetMs = clock.offsetMs, rememberBluetoothOffsets = false),
  )
}
