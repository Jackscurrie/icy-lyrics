package com.icy.lyrics

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.MultiProcessDataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icy.lyrics.core.lyrics.model.LyricsSource
import com.icy.lyrics.core.lyrics.model.LyricsSyncKind
import com.icy.lyrics.core.lyrics.model.SyllableLyrics
import com.icy.lyrics.core.lyrics.model.TrackIdentity
import com.icy.lyrics.core.lyrics.parser.TtmlParser
import com.icy.lyrics.core.lyrics.provider.LyricsProviderId
import com.icy.lyrics.core.platform.database.IcyLyricsDatabase
import com.icy.lyrics.core.platform.settings.AppSettings
import com.icy.lyrics.core.platform.settings.BackgroundStyle
import com.icy.lyrics.core.platform.settings.SettingsDefaults
import com.icy.lyrics.core.platform.settings.SettingsBackend
import com.icy.lyrics.core.platform.settings.SettingsRepository
import com.icy.lyrics.core.platform.storage.CachedLyrics
import com.icy.lyrics.core.platform.storage.LocalTtmlRepository
import com.icy.lyrics.core.platform.storage.LyricsCacheRepository
import com.icy.lyrics.core.platform.timing.BluetoothDeviceKeyFactory
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import com.icy.lyrics.core.platform.timing.BluetoothTimingResolver
import com.icy.lyrics.core.platform.timing.DeviceTimingRepository
import com.icy.lyrics.creator.CreatorDraftStore
import com.icy.lyrics.creator.CreatorFragment
import com.icy.lyrics.creator.CreatorLine
import com.icy.lyrics.creator.CreatorMetadata
import com.icy.lyrics.creator.CreatorProject
import com.icy.lyrics.creator.CreatorToken
import com.icy.lyrics.creator.CreatorTtmlCodec
import com.icy.lyrics.creator.deserializeCreatorProjectJson
import com.icy.lyrics.creator.serializeCreatorProjectJson
import com.icy.lyrics.creator.synchronizeTiming
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercise real Android persistence and native counter code on the debug app,
 * not a fake DAO or JVM-only serializer. Signed optimized APKs are exercised
 * independently by :release-smoke, without depending on obfuscated internals.
 * Every write is under a newly allocated cache directory. Never opens the production
 * Room singleton for writes, changes a user's settings, or deletes a user's draft.
 */
@RunWith(AndroidJUnit4::class)
class ReleasePersistenceDeviceTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()

  @Test fun preferencesAndSettingsSerializationSurviveAStoreReopen() = runBlocking {
    inIsolatedDirectory { directory ->
      val file = File(directory, "settings.preferences_pb")
      val enabled = booleanPreferencesKey("icy_database_enabled")
      val delay = intPreferencesKey("lyric_delay_ms")
      val encodedSettings = stringPreferencesKey("serialized_settings_fixture")
      val expected = AppSettings(
        globalTimingOffsetMs = 275,
        backgroundStyle = BackgroundStyle.STATIC_BLURRED,
        icyDatabaseEnabled = false,
      )
      val firstJob = SupervisorJob()
      try {
        val store = PreferenceDataStoreFactory.create(
          scope = CoroutineScope(firstJob + Dispatchers.IO), produceFile = { file },
        )
        store.edit {
          it[enabled] = expected.icyDatabaseEnabled
          it[delay] = expected.globalTimingOffsetMs
          it[encodedSettings] = Json.encodeToString(AppSettings.serializer(), expected)
        }
        assertEquals(275, store.data.first()[delay])
      } finally {
        stopStore(firstJob)
      }
      val secondJob = SupervisorJob()
      try {
        val reopened = PreferenceDataStoreFactory.create(
          scope = CoroutineScope(secondJob + Dispatchers.IO), produceFile = { file },
        ).data.first()
        assertEquals(false, reopened[enabled])
        assertEquals(275, reopened[delay])
        assertEquals(expected, Json.decodeFromString(AppSettings.serializer(), reopened[encodedSettings]!!))
      } finally {
        stopStore(secondJob)
      }

      // The Android backend has a process-wide delegate. Read it through the real
      // production API, but do not replace its file or mutate live user settings.
      val current = SettingsRepository(context).current()
      assertTrue(current.globalTimingOffsetMs in
        SettingsDefaults.MIN_TIMING_OFFSET_MS..SettingsDefaults.MAX_TIMING_OFFSET_MS)
    }
  }

  @Test fun multiProcessDataStoreExercisesNativeCounterMappingAndUpdates() = runBlocking {
    inIsolatedDirectory { directory ->
      val file = File(directory, "native-counter-smoke.txt")
      val firstJob = SupervisorJob()
      try {
        val store = MultiProcessDataStoreFactory.create(
          serializer = CounterTextSerializer,
          scope = CoroutineScope(firstJob + Dispatchers.IO),
          produceFile = { file },
        )
        assertEquals("0", store.data.first())
        // Unlike single-process Preferences DataStore, this coordinator maps the
        // shared version counter through libdatastore_shared_counter JNI. These
        // updates execute its locking/increment path on the installed ABI.
        coroutineScope {
          repeat(4) {
            launch(Dispatchers.IO) {
              repeat(5) { store.updateData { previous -> (previous.toInt() + 1).toString() } }
            }
          }
        }
        assertEquals("20", store.data.first())
        assertEquals("20", file.readText())
      } finally {
        stopStore(firstJob)
      }
      val secondJob = SupervisorJob()
      try {
        val reopened = MultiProcessDataStoreFactory.create(
          serializer = CounterTextSerializer,
          scope = CoroutineScope(secondJob + Dispatchers.IO),
          produceFile = { file },
        )
        assertEquals("20", reopened.data.first())
        assertEquals("21", reopened.updateData { (it.toInt() + 1).toString() })
      } finally {
        stopStore(secondJob)
      }
    }
  }

  @Test fun bluetoothOffsetsSurviveReopenRenameAndTemporaryGlobalTiming() = runBlocking {
    inIsolatedDirectory { directory ->
      val file = File(directory, "bluetooth.db")
      fun openFixture() = Room.databaseBuilder(context, IcyLyricsDatabase::class.java, file.absolutePath).build()
      fun device(address: String) = BluetoothRoute(
        BluetoothDeviceKeyFactory.create(address, 8, "Studio"), "Studio", 8, BluetoothIdentityKind.ADDRESS_HASH,
      )
      val one = device("DA:4C:10:DE:00:00")
      val two = device("DA:4C:10:DE:00:01")
      val initial = openFixture()
      try {
        val profiles = DeviceTimingRepository(initial.deviceTimingDao())
        profiles.save(one, 330)
        profiles.save(two, -290)
      } finally {
        initial.close()
      }
      val reopened = openFixture()
      try {
        val profiles = DeviceTimingRepository(reopened.deviceTimingDao())
        val route = MutableStateFlow<BluetoothRoute?>(one.copy(displayName = "Renamed"))
        val preferences = SettingsRepository(object : SettingsBackend {
          override val settings = MutableStateFlow(AppSettings(globalTimingOffsetMs = 50, rememberBluetoothTiming = true))
          override suspend fun update(transform: (AppSettings) -> AppSettings) { settings.value = transform(settings.value) }
          override suspend fun isLegacyCleanupComplete() = true
          override suspend fun markLegacyCleanupComplete() = Unit
        })
        val active = BluetoothTimingResolver(preferences, profiles, route).effectiveOffset
        assertEquals(330, active.first().offsetMs)
        assertEquals("Renamed", active.first().route?.displayName)
        route.value = two
        assertEquals(-290, active.first().offsetMs)
        preferences.setRememberBluetoothTiming(false)
        assertEquals(50, active.first().offsetMs)
        preferences.setRememberBluetoothTiming(true)
        assertEquals(-290, active.first().offsetMs)
        profiles.delete(two.deviceKey)
        assertEquals(50, active.first().offsetMs)
        route.value = one
        assertEquals(330, active.first().offsetMs)
        route.value = null
        assertEquals(50, active.first().offsetMs)
      } finally {
        reopened.close()
      }
    }
  }

  @Test fun roomLocalTtmlAndProviderCacheSurviveDatabaseReopen() = runBlocking {
    inIsolatedDirectory { directory ->
      val file = File(directory, "release-smoke.db")
      val project = timedProject()
      val track = TrackIdentity(project.uri, "Persistence fixture", listOf("Icy test"), durationMs = 2_000)
      val raw = CreatorTtmlCodec.encodeForExport(project).rawTtml
      val localDocument = TtmlParser.parse(raw, track.uri)
      val cachedDocument = TtmlParser.parse(raw, track.uri, LyricsSource.ICY_DATABASE)
      // Do not use IcyLyricsDatabase.open(): its singleton belongs to the app and
      // could otherwise return the live database regardless of the requested name.
      fun openFixture() = Room.databaseBuilder(context, IcyLyricsDatabase::class.java, file.absolutePath).build()
      val database = openFixture()
      try {
        LocalTtmlRepository(database.localTtmlDao()).save(track, raw, localDocument)
        LyricsCacheRepository(database.lyricsCacheDao()).put(
          LyricsProviderId.ICY_DATABASE, track, cachedDocument,
          rawPayload = raw, rawFormat = "ttml", sourceVerified = true,
        )
        assertEquals(1, database.localTtmlDao().count())
      } finally {
        database.close()
      }
      val reopened = openFixture()
      try {
        val local = LocalTtmlRepository(reopened.localTtmlDao()).get(track)
        assertNotNull("Room and serialization must restore saved TTML", local)
        assertEquals(raw, local!!.rawTtml)
        assertEquals(localDocument, local.document)
        assertEquals(LyricsSyncKind.SYLLABLE, local.document.syncKind)
        val cache = LyricsCacheRepository(reopened.lyricsCacheDao()).get(LyricsProviderId.ICY_DATABASE, track)
        assertTrue("The re-opened provider cache must be a decoded hit", cache is CachedLyrics.Hit)
        cache as CachedLyrics.Hit
        assertEquals(cachedDocument, cache.document)
        assertEquals(raw, cache.rawPayload)
        assertTrue(cache.sourceVerified)
        assertFalse(cache.isExpired)
      } finally {
        reopened.close()
      }
    }
  }

  @Test fun creatorAtomicDraftAndWordTimedExportRoundTrip() = runBlocking {
    inIsolatedDirectory { directory ->
      val isolatedContext = object : ContextWrapper(context) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = directory
      }
      val project = timedProject()
      val serialized = serializeCreatorProjectJson(project)
      val saved = CreatorDraftStore(isolatedContext).save(project.uri, serialized)
      val loaded = CreatorDraftStore(isolatedContext).load(project.uri)
      assertEquals(saved, loaded)
      val restored = deserializeCreatorProjectJson(loaded!!.serializedProject)
      assertEquals(project, restored)
      val export = CreatorTtmlCodec.encodeForExport(restored)
      assertFalse(export.exportedAsStaticDraft)
      assertEquals(0, export.omittedTimingIssueCount)
      val exportedFile = File(directory, "fixture.ttml")
      exportedFile.writeText(export.rawTtml)
      val parsed = TtmlParser.parse(exportedFile.readText(), project.uri)
      assertTrue(parsed is SyllableLyrics)
      parsed as SyllableLyrics
      assertEquals("Test words", parsed.lines.single().lead.text)
      assertEquals(listOf(0L, 500L), parsed.lines.single().lead.tokens.map { it.startMs })
      assertEquals(listOf(500L, 1_000L), parsed.lines.single().lead.tokens.map { it.endMs })
    }
  }

  private fun timedProject() = CreatorProject(
    uri = "spotify:track:0000000000000000000000",
    metadata = CreatorMetadata(name = "Persistence fixture", artists = listOf("Icy test")),
    lines = listOf(CreatorLine(tokens = listOf(
      CreatorToken(
        fragments = listOf(CreatorFragment(text = "Test", startTimeMs = 0L, endTimeMs = 500L)),
        boundaryAfter = " ",
      ),
      CreatorToken(fragments = listOf(CreatorFragment(text = "words", startTimeMs = 500L, endTimeMs = 1_000L))),
    )).synchronizeTiming()),
  )

  private suspend fun inIsolatedDirectory(block: suspend (File) -> Unit) {
    val directory = Files.createTempDirectory(context.cacheDir.toPath(), "release-persistence-").toFile()
    try {
      withTimeout(30_000) { block(directory) }
    } finally {
      // Verify the exact generated target before deleting only this test's files.
      check(directory.parentFile?.canonicalFile == context.cacheDir.canonicalFile)
      check(directory.name.startsWith("release-persistence-"))
      check(directory.deleteRecursively()) { "Could not remove isolated persistence fixture" }
    }
  }

  private suspend fun stopStore(job: Job) = withContext(NonCancellable) { job.cancelAndJoin() }

  private object CounterTextSerializer : Serializer<String> {
    override val defaultValue = "0"
    override suspend fun readFrom(input: InputStream): String = input.readBytes().toString(Charsets.UTF_8)
    override suspend fun writeTo(t: String, output: OutputStream) { output.write(t.toByteArray(Charsets.UTF_8)) }
  }
}
