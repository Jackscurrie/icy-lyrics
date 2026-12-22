package com.icy.lyrics.androidauto.passenger

import com.icy.lyrics.core.lyrics.model.LineLyrics
import com.icy.lyrics.core.lyrics.model.LyricsDocument
import com.icy.lyrics.core.lyrics.model.LyricsMetadata
import com.icy.lyrics.core.lyrics.model.StaticLyrics
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.model.VocalLine
import com.icy.lyrics.core.lyrics.model.withMetadata
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlinx.serialization.json.Json

/**
 * The phone pushes a scene once and sends a clock on playback changes.
 * A guest request also prompts a reply so the clocks can resynchronize.
 * No Android parcels, extras, file paths, credentials or media IDs on the wire.
 */
internal object PassengerProtocol {
  private const val MAGIC = 0x49435902 // ICY, version 2
  private const val MAX_DOC = 1024 * 1024
  private const val MAX_PACKED = 256 * 1024
  private const val MAX_ART = 128 * 1024
  const val MAX_TIME = 86_400_000L
  const val MAX_OFFSET = 5_000
  const val MAX_SPEED = 8f

  enum class Action { POLL, TOGGLE, PREVIOUS, NEXT, SEEK }
  enum class Status { WAITING, LOADING, READY, EMPTY, FAILED, TOO_LARGE }

  data class Request(val revision: Int, val action: Action = Action.POLL, val seekMs: Long = 0) {
    fun permitted(allow: Boolean, activeRevision: Int, duration: Long?): Boolean =
      allow && revision == activeRevision && revision > 0 && action != Action.POLL &&
        (action != Action.SEEK || seekMs in 0..(duration ?: MAX_TIME))
  }

  data class Scene(
    val title: String,
    val artist: String,
    val duration: Long?,
    val status: Status,
    val document: LyricsDocument?,
    val art: ByteArray?,
    val controls: Boolean,
  )

  data class Clock(val positionMs: Long, val playing: Boolean, val speed: Float, val offsetMs: Int) {
    fun atArrival(oneWayMs: Long, duration: Long?): Long {
      val advance = if (playing) (oneWayMs.coerceIn(0, 200) * speed).toLong() else 0L
      return (positionMs + advance).coerceIn(0L, duration ?: MAX_TIME)
    }
  }

  fun hello(output: DataOutputStream, code: Int) = with(output) {
    require(code in 1000..9999)
    writeInt(MAGIC)
    writeInt(code)
    flush()
  }

  fun readHello(input: DataInputStream): Int {
    require(input.readInt() == MAGIC)
    return input.readInt().also { require(it in 1000..9999) }
  }

  fun request(output: DataOutputStream, request: Request) = with(output) {
    writeInt(request.revision)
    writeByte(request.action.ordinal)
    writeLong(request.seekMs)
    flush()
  }

  fun readRequest(input: DataInputStream): Request = with(input) {
    val revision = readInt().also { require(it >= 0) }
    val action = requireNotNull(Action.entries.getOrNull(readUnsignedByte()))
    Request(revision, action, readLong().also { require(it in 0..MAX_TIME) })
  }

  fun writeScene(output: DataOutputStream, revision: Int, scene: Scene?) = with(output) {
    writeInt(revision)
    writeBoolean(scene != null)
    if (scene == null) return@with
    val doc = scene.document?.let(::pack)
    val status = if (scene.status == Status.READY && doc == null) Status.TOO_LARGE else scene.status
    writeByte(status.ordinal)
    writeBoolean(scene.controls)
    writeUTF(scene.title.take(384))
    writeUTF(scene.artist.take(384))
    writeLong(scene.duration?.coerceIn(0L, MAX_TIME) ?: -1L)
    field(doc, MAX_PACKED)
    field(scene.art, MAX_ART)
    flush()
  }

  fun readScene(input: DataInputStream, previous: Int): Pair<Int, Scene?> = with(input) {
    val revision = readInt().also { require(it > 0) }
    if (!readBoolean()) {
      require(revision == previous)
      return revision to null
    }
    require(revision > previous)
    val status = requireNotNull(Status.entries.getOrNull(readUnsignedByte()))
    val controls = readBoolean()
    val title = readUTF().also { require(it.length <= 384) }
    val artist = readUTF().also { require(it.length <= 384) }
    val duration = readLong().also { require(it in -1..MAX_TIME) }.takeIf { it > 0 }
    val document = field(MAX_PACKED)?.let(::unpack)
    require((document != null) == (status == Status.READY))
    revision to Scene(title, artist, duration, status, document, field(MAX_ART), controls)
  }

  fun writeClock(output: DataOutputStream, clock: Clock) = with(output) {
    writeLong(clock.positionMs.coerceIn(0L, MAX_TIME))
    writeBoolean(clock.playing)
    writeFloat(clock.speed.coerceIn(0f, MAX_SPEED))
    writeInt(clock.offsetMs.coerceIn(-MAX_OFFSET, MAX_OFFSET))
    flush()
  }

  fun readClock(input: DataInputStream): Clock = with(input) {
    Clock(
      readLong().also { require(it in 0L..MAX_TIME) }, readBoolean(),
      readFloat().also { require(it.isFinite() && it in 0f..MAX_SPEED) },
      readInt().also { require(it in -MAX_OFFSET..MAX_OFFSET) },
    )
  }

  private fun DataOutputStream.field(bytes: ByteArray?, max: Int) {
    val data = bytes?.takeIf { it.size <= max }
    writeInt(data?.size ?: 0)
    if (data != null) write(data)
  }

  private fun DataInputStream.field(max: Int): ByteArray? {
    val count = readInt().also { require(it in 0..max) }
    return if (count == 0) null else ByteArray(count).also { readFully(it) }
  }

  private fun pack(document: LyricsDocument): ByteArray? {
    if (!document.fits()) return null
    val clean = document.withMetadata(LyricsMetadata(instrumental = document.metadata.instrumental))
    val text = Json.encodeToString(LyricsDocument.serializer(), clean).encodeToByteArray()
    if (text.size > MAX_DOC) return null
    val result = ByteArrayOutputStream()
    DeflaterOutputStream(result).use { it.write(text) }
    return result.toByteArray().takeIf { it.size <= MAX_PACKED }
  }

  private fun unpack(bytes: ByteArray): LyricsDocument {
    val text = ByteArrayOutputStream()
    InflaterInputStream(ByteArrayInputStream(bytes)).use { compressed ->
      val chunk = ByteArray(8192)
      while (true) {
        val n = compressed.read(chunk)
        if (n < 0) break
        require(text.size() + n <= MAX_DOC)
        text.write(chunk, 0, n)
      }
    }
    val doc = Json.decodeFromString(LyricsDocument.serializer(), text.toString("UTF-8"))
    require(doc.fits())
    return doc.withMetadata(LyricsMetadata(instrumental = doc.metadata.instrumental))
  }

  private fun VocalLine.valid() = startMs in 0..endMs && endMs <= MAX_TIME && tokens.size <= 512 &&
    tokens.all { it.startMs in 0..it.endMs && it.endMs <= MAX_TIME && it.text.length <= 1024 } &&
    tokens.sumOf { it.text.length } <= 4096

  private fun LyricsDocument.fits(): Boolean {
    return when (this) {
      is StaticLyrics -> lines.size <= 2500 && lines.all { it.text.length <= 4096 }
      is LineLyrics -> lines.size <= 2500 && lines.all {
        it.text.length <= 4096 && it.startMs in 0..it.endMs && it.endMs <= MAX_TIME
      }
      is SyllableLyrics -> lines.size <= 2500 && lines.all { line ->
        line.lead.valid() && line.background.size <= 24 && line.background.all { it.valid() }
      }
    }
  }
}
