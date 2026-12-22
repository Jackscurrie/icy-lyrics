package com.icy.lyrics.androidauto.passenger

import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Action
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Clock
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Request
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Scene
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Status
import com.icy.lyrics.core.lyrics.model.LineLyrics
import com.icy.lyrics.core.lyrics.model.LyricToken
import com.icy.lyrics.core.lyrics.model.LyricsDocument
import com.icy.lyrics.core.lyrics.model.LyricsMetadata
import com.icy.lyrics.core.lyrics.model.StaticLyricLine
import com.icy.lyrics.core.lyrics.model.StaticLyrics
import com.icy.lyrics.core.lyrics.model.SyllableLyricLine
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.model.TimedLyricLine
import com.icy.lyrics.core.lyrics.model.VocalLine
import com.icy.lyrics.core.lyrics.model.withMetadata
import com.icy.lyrics.core.lyrics.model.withTrackUri
import com.icy.lyrics.core.lyrics.timing.PlaybackClock
import com.icy.lyrics.core.platform.storage.TrackKeys
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.AppSettings
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.LyricsDiagnosticsUi
import com.icy.lyrics.ui.LyricsUiStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PassengerProtocolTest {
  private val protocol = PassengerProtocol
  private val vocal = VocalLine(3000, 3300, listOf(
    LyricToken("snow", 3000, 3100, true), LyricToken("fall", 3100, 3300),
  ))
  private val words = SyllableLyrics(
    LyricsMetadata("file:///private/path", sourceLabel = "private", songwriters = listOf("name")),
    listOf(SyllableLyricLine(vocal, listOf(vocal.copy(oppositeAligned = true)), true)),
  )
  private val song = NowPlayingSnapshot("test", "Title", "Artist", "Album", 50_000,
    4000, 1f, 3, null, 1000, "hidden", "hidden", mapOf("secret" to "private"), 99)
  private val state = IcyLyricsUiState(true, nowPlaying = song,
    lyrics = LyricsUiStatus.Ready(words.withTrackUri(song.identity.exactStorageKey)))
  private fun encode(write: (DataOutputStream) -> Unit) = ByteArrayOutputStream().apply {
    DataOutputStream(this).use(write)
  }.toByteArray()

  private fun ByteArray.read() = DataInputStream(ByteArrayInputStream(this))
  private fun scene(doc: LyricsDocument) = Scene("雪❄", "Artist", 4200, Status.READY, doc, null, false)
  private fun roundtrip(doc: LyricsDocument) = protocol.readScene(
    encode { protocol.writeScene(it, 1, scene(doc)) }.read(), 0,
  ).second!!

  @Test fun carriesAllLineTypesAndStripsMetadata() {
    for (doc in listOf(words, StaticLyrics(lines = listOf(StaticLyricLine("music"))),
      LineLyrics(lines = listOf(TimedLyricLine("a", 500, 1500))))) {
      val result = roundtrip(doc)
      assertEquals("雪❄", result.title)
      assertEquals(doc.withMetadata(LyricsMetadata()), result.document)
    }
  }

  @Test fun clockOnlyIs23BytesWithoutDuplicatingMetadataOrArt() {
    val clock = Clock(1000, true, 1f, -170)
    val bytes = encode { it.writeBoolean(true); protocol.writeScene(it, 3, null); protocol.writeClock(it, clock) }
    assertEquals(23, bytes.size)
    val stream = bytes.read()
    assertTrue(stream.readBoolean())
    assertNull(protocol.readScene(stream, 3).second)
    assertEquals(clock, protocol.readClock(stream))
    assertEquals(0, stream.available())
  }

  @Test fun clockEstimateResistsOutliersAndTracksLinkChanges() {
    val latency = PassengerLatency()
    assertEquals(0, latency.oneWay)
    listOf(22L, 20L, 26L, 18L, 340L, -10L, 501L).forEach(latency::record)
    assertEquals(11L, latency.oneWay)
    repeat(4) { latency.record(40) }
    assertEquals(20L, latency.oneWay)
  }

  @Test fun repeatedSessionEventsAndSeeksOnlySendClockAndOneEffectiveOffset() {
    val source = PassengerSource(false)
    assertTrue(source.update(state))
    assertFalse(source.update(state.copy(
      nowPlaying = song.copy(positionMs = 8000),
      settings = AppSettings(globalTimingOffsetMs = 700, activeBluetoothTimingOffsetMs = -60),
    )))
    assertEquals(Clock(8510, true, 1f, -60), source.clock(1510))
    assertEquals(1, source.revision)
    assertTrue(source.update(state.copy(lyrics = LyricsUiStatus.Loading())))
    assertTrue(source.update(state.copy(nowPlaying = song.copy(title = "Other"), lyrics = LyricsUiStatus.Empty("private"))))
    assertEquals(Status.EMPTY, source.scene().status)
    assertTrue(source.update(state.copy(notificationAccess = false)))
    assertEquals(Status.WAITING, source.scene().status)
    assertNull(source.scene().document)
    assertEquals("", source.scene().title)
  }

  @Test fun elapsedTimeIsReceiverLocalAndPausedClocksDoNotDrift() {
    assertEquals(920L, Clock(900, true, 2f, 500).atArrival(10, 1000))
    assertEquals(900L, Clock(900, false, 1f, -50).atArrival(500, 1000))
    assertEquals(955L, Clock(900, true, 1f, 0).atArrival(500, 955))
    assertEquals(1100L, Clock(900, true, 1f, 0).atArrival(4000, null))
  }

  @Test fun switchingTracksClearsOldWordsAndInvalidatesQueuedControlsBeforeLoading() {
    val source = PassengerSource(true)
    val first = song.copy(rawMediaId = "spotify:local:one")
    val second = song.copy(rawMediaId = "spotify:local:two", title = "Other")
    val initial = state.copy(nowPlaying = first, lyrics = LyricsUiStatus.Ready(words.withTrackUri(first.rawMediaId!!)))
    assertTrue(source.update(initial))
    assertEquals(Status.READY, source.scene().status)
    val queued = Request(source.revision, Action.SEEK, 4000)
    assertTrue(source.update(initial.copy(nowPlaying = second)))
    assertEquals("Other", source.scene().title)
    assertEquals(Status.LOADING, source.scene().status)
    assertNull(source.scene().document)
    assertFalse(queued.permitted(true, source.revision, second.durationMs))
    assertFalse(source.update(state.copy(nowPlaying = second, lyrics = LyricsUiStatus.Loading())))
    assertTrue(source.update(state.copy(nowPlaying = second, lyrics = LyricsUiStatus.Ready(words.withTrackUri(second.rawMediaId!!)))))
    assertEquals(Status.READY, source.scene().status)
  }

  @Test fun resolvedCatalogueAliasUsesOriginalLookupIdentityAndNeverTransmitsIt() {
    val source = PassengerSource(false)
    val aliased = state.copy(
      lyrics = LyricsUiStatus.Ready(words.withTrackUri("spotify:track:abcdefghijklmnopqrstuv")),
      diagnostics = LyricsDiagnosticsUi(trackUri = "sha256:${TrackKeys.privacyHash(song.identity.exactStorageKey)}"),
    )
    assertTrue(source.update(aliased))
    val sent = source.scene()
    assertEquals(Status.READY, sent.status)
    assertNull(roundtrip(sent.document!!).document!!.metadata.trackUri)
    assertTrue(source.update(aliased.copy(nowPlaying = song.copy(title = "Other"))))
    assertEquals(Status.LOADING, source.scene().status)
    assertNull(source.scene().document)
  }

  @Test fun twoIndependentRendererClocksAgreeAfterLatencyPauseAndSeek() {
    val host = PlaybackClock()
    val guest = PlaybackClock()
    val source = PassengerSource(true)
    val latency = PassengerLatency().apply { repeat(3) { record(40L) } }
    val settings = AppSettings(globalTimingOffsetMs = 330, activeBluetoothTimingOffsetMs = -80)
    val differentBootTime = 500_000L
    for ((index, snapshot) in listOf(
      song, song.copy(positionMs = 9000L, playbackState = 2, playbackSpeed = 0f),
      song.copy(positionMs = 22000L, playbackSpeed = 1.5f), song.copy(positionMs = 3000L),
    ).withIndex()) {
      val senderNow = 1000L + index * 5000L
      val sample = snapshot.copy(capturedAtElapsedMs = senderNow)
      host.update(sample.asPlaybackSample())
      source.update(state.copy(nowPlaying = sample, settings = settings))
      val clock = protocol.readClock(encode { protocol.writeClock(it, source.clock(senderNow)) }.read())
      val receiverNow = senderNow + differentBootTime + latency.oneWay
      guest.update(sample.asPlaybackSample().copy(
        positionMs = clock.atArrival(latency.oneWay, sample.durationMs), sampledAtMs = receiverNow,
        isPlaying = clock.playing, playbackSpeed = clock.speed,
      ))
      for (t in listOf(0L, 220L, 940L, 1990L)) {
        val a = host.frameAt(senderNow + latency.oneWay + t, settings.effectiveTimingOffsetMs)!!
        val b = guest.frameAt(receiverNow + t, clock.offsetMs)!!
        assertEquals(a.rawPositionMs, b.rawPositionMs)
        assertEquals(a.lyricsPositionMs, b.lyricsPositionMs)
      }
    }
  }

  @Test fun commandsNeedConsentAndCurrentTrackAndDuration() {
    val seek = Request(1, Action.SEEK, 50)
    assertFalse(seek.permitted(false, 1, 400))
    assertFalse(seek.permitted(true, 2, 400))
    assertFalse(seek.permitted(true, 1, 49))
    assertFalse(Request(1).permitted(true, 1, 400))
    assertTrue(seek.permitted(true, 1, 400))
    assertEquals(seek, protocol.readRequest(encode { protocol.request(it, seek) }.read()))
    assertEquals(1234, protocol.readHello(encode { protocol.hello(it, 1234) }.read()))
    assertFailsWith<IllegalArgumentException> { protocol.readRequest(encode { it.writeInt(1); it.writeByte(127) }.read()) }
    assertFailsWith<IllegalArgumentException> { protocol.readHello(encode { it.writeInt(0) }.read()) }
  }

  @Test fun rejectsTruncationUnknownRevisionsAndMaliciousClocks() {
    val bytes = encode { protocol.writeScene(it, 2, scene(words)) }
    assertFailsWith<EOFException> { protocol.readScene(bytes.copyOf(bytes.size - 1).read(), 1) }
    assertFailsWith<IllegalArgumentException> { protocol.readScene(bytes.read(), 2) }
    assertFailsWith<IllegalArgumentException> { protocol.readScene(encode { protocol.writeScene(it, 2, null) }.read(), 1) }
    assertFailsWith<IllegalArgumentException> {
      protocol.readClock(encode { protocol.writeClock(it, Clock(400, true, Float.NaN, 0)) }.read())
    }
  }

  @Test fun unreasonableLyricsFailClosedWithArtworkStillAvailable() {
    val bad = StaticLyrics(lines = listOf(StaticLyricLine("a".repeat(4100))))
    val bytes = encode { protocol.writeScene(it, 2, scene(bad).copy(art = byteArrayOf(42))) }
    val result = protocol.readScene(bytes.read(), 1).second!!
    assertNull(result.document)
    assertEquals(Status.TOO_LARGE, result.status)
    assertEquals(42, result.art!!.single().toInt())
    assertEquals(Status.TOO_LARGE, roundtrip(LineLyrics(lines = listOf(TimedLyricLine("a", 42, Long.MAX_VALUE)))).status)
  }

  @Test fun compressedAndDecompressedSizesAreBoundedBeforeRendering() {
    fun frame(payload: ByteArray, size: Int) = encode {
      it.writeInt(1); it.writeBoolean(true); it.writeByte(Status.READY.ordinal)
      it.writeBoolean(false); it.writeUTF("a"); it.writeUTF("b"); it.writeLong(20000)
      it.writeInt(size); it.write(payload); it.writeInt(0)
    }
    for (size in listOf(-2, Int.MAX_VALUE)) {
      assertFailsWith<IllegalArgumentException> { protocol.readScene(frame(byteArrayOf(), size).read(), 0) }
    }
    val expanded = ByteArrayOutputStream().apply {
      DeflaterOutputStream(this).use { it.write(ByteArray(1024 * 1024 + 1)) }
    }.toByteArray()
    assertFailsWith<IllegalArgumentException> { protocol.readScene(frame(expanded, expanded.size).read(), 0) }
  }
}
