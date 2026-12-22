package com.icy.lyrics.androidauto

import android.content.Context
import android.content.SharedPreferences
import androidx.car.app.connection.CarConnection
import androidx.core.content.edit
import androidx.lifecycle.MutableLiveData
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icy.lyrics.IcyLyricsApplication
import com.icy.lyrics.controller.AndroidMobileBackend
import com.icy.lyrics.controller.MobileBackend
import com.icy.lyrics.core.platform.settings.AppSettings
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import com.icy.lyrics.core.platform.timing.EffectiveTimingOffset
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android lifecycle and preferences, with synthetic projection and audio route signals. */
@RunWith(AndroidJUnit4::class)
class CarTimingDeviceTest {
  private val first = CarBluetoothDevice("bt:address:0000000000000011", "Stereo", true)
  private val second = CarBluetoothDevice("bt:address:0000000000000022", "Stereo", true)
  private val pioneer = CarProfile("one", "Pioneer", first.key, 240)
  private val ford = CarProfile("two", "Mach-E", second.key, -80)
  private val baseline = EffectiveTimingOffset(50, null, false)

  @Test fun projectionFollowsTheUniqueLinkedDeviceAndManualChoiceEndsAtDisconnect() = withProfiles {
    bluetooth.value = listOf(first, second.copy(connected = false))
    session {
      save(pioneer)
      save(ford)
      assertEquals(baseline, deviceTiming.first())
      connection.value = CarConnection.CONNECTION_TYPE_PROJECTION
      selection.first { it.active == pioneer }
      assertEquals(EffectiveTimingOffset(240, pioneer.route, true), deviceTiming.first())

      bluetooth.value = listOf(first, second)
      selection.first { it.matches.size == 2 }
      assertNull(selection.value.active)
      assertEquals(baseline, deviceTiming.first())
      select(ford.id)
      assertEquals(EffectiveTimingOffset(-80, ford.route, true), deviceTiming.first())
      bluetooth.value = listOf(first)
      selection.first { it.connected == setOf(first.key) }
      assertEquals(ford, selection.value.active)

      connection.value = CarConnection.CONNECTION_TYPE_NOT_CONNECTED
      selection.first { !it.projected }
      assertNull(selection.value.manualId)
      assertEquals(baseline, deviceTiming.first())
      bluetooth.subscriptionCount.first { it == 0 }
      connection.value = CarConnection.CONNECTION_TYPE_PROJECTION
      selection.first { it.active == pioneer }
      bluetooth.value = listOf(second)
      selection.first { it.active == ford }
      assertEquals(EffectiveTimingOffset(-80, ford.route, true), deviceTiming.first())
    }
  }

  @Test fun musicRouteAloneCanIdentifyACarWithoutReplacingItsNormalBluetoothDelay() = withProfiles {
    val route = BluetoothRoute(first.key, first.label, 8, BluetoothIdentityKind.ADDRESS_HASH)
    val normal = EffectiveTimingOffset(-150, route, true)
    phone.deviceTiming.value = normal
    granted.value = false
    session {
      save(pioneer)
      connection.value = CarConnection.CONNECTION_TYPE_PROJECTION
      selection.first { it.projected }
      assertNull(selection.value.active)
      // The route itself doesn't change when access is granted or revoked.
      granted.value = true
      selection.first { it.active == pioneer }
      assertEquals(EffectiveTimingOffset(240, pioneer.route, true), deviceTiming.first())
      setDeviceTiming(pioneer.route, 310)
      assertEquals(EffectiveTimingOffset(310, pioneer.route, true), deviceTiming.first())
      assertTrue(phone.writes.isEmpty())
      granted.value = false
      selection.first { it.active == null }
      assertEquals(normal, deviceTiming.first())
      granted.value = true
      selection.first { it.active?.offsetMs == 310 }
      connection.value = CarConnection.CONNECTION_TYPE_NOT_CONNECTED
      selection.first { !it.projected }
      assertEquals(normal, deviceTiming.first())
      setDeviceTiming(route, 20)
      assertEquals(listOf(route to 20), phone.writes)
    }
  }

  @Test fun manualTimingSurvivesSessionRecreationWithoutNearbyDevicesPermission() = withProfiles {
    val rental = CarProfile("rental", "Rental")
    granted.value = false
    connection.value = CarConnection.CONNECTION_TYPE_PROJECTION
    session {
      save(rental)
      selection.first { it.projected }
      select(rental.id)
      assertEquals(EffectiveTimingOffset(50, rental.route, false), deviceTiming.first())
      setDeviceTiming(rental.route, -170)
      assertEquals(EffectiveTimingOffset(-170, rental.route, true), deviceTiming.first())
      assertTrue(phone.writes.isEmpty())
      assertEquals(0, bluetooth.subscriptionCount.value)
    }
    session {
      selection.first { it.projected }
      assertNull(selection.value.manualId)
      assertEquals(baseline, deviceTiming.first())
      select(rental.id)
      assertEquals(EffectiveTimingOffset(-170, rental.route, true), deviceTiming.first())
      setDeviceTiming(rental.route, null)
      phone.settings.value = phone.settings.value.copy(globalTimingOffsetMs = 90)
      assertEquals(EffectiveTimingOffset(90, rental.route, false), deviceTiming.first())
      assertTrue(phone.writes.isEmpty())
    }
    assertEquals(CarSelection(profiles = listOf(rental)), CarProfileStore(prefs).read())
  }

  @Test fun devicePickerIsPermissionGatedAndCannotActivateProfilesOutsideProjection() = withProfiles {
    bluetooth.value = listOf(first)
    granted.value = false
    session {
      save(pioneer)
      observePicker(true)
      assertEquals(0, bluetooth.subscriptionCount.value)
      granted.value = true
      choices.first { it == listOf(first) }
      assertNull(selection.value.active)
      assertEquals(baseline, deviceTiming.first())
      granted.value = false
      choices.first { it.isEmpty() }
      bluetooth.subscriptionCount.first { it == 0 }
      observePicker(false)
    }
  }

  private class PhoneBackend(app: IcyLyricsApplication, initial: EffectiveTimingOffset) :
    MobileBackend by AndroidMobileBackend(app.container.services) {
    override val settings = MutableStateFlow(AppSettings(globalTimingOffsetMs = 50))
    override val deviceTiming = MutableStateFlow(initial)
    val writes = mutableListOf<Pair<BluetoothRoute, Int?>>()
    override suspend fun setDeviceTiming(route: BluetoothRoute, value: Int?) {
      writes += route to value
    }
  }

  private inner class Fixture(app: IcyLyricsApplication, val prefs: SharedPreferences) {
    val connection = MutableLiveData(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
    val granted = MutableStateFlow(true)
    val bluetooth = MutableStateFlow<List<CarBluetoothDevice>>(emptyList())
    val phone = PhoneBackend(app, baseline)

    suspend fun session(test: suspend CarTimingBackend.() -> Unit) {
      val job = Job(currentCoroutineContext().job)
      val scope = CoroutineScope(job + Dispatchers.Main.immediate)
      try {
        val backend = CarTimingBackend(phone, scope, CarProfileStore(prefs), connection, granted) { bluetooth }
        backend.connectionType.first { it == connection.value }
        backend.test()
      } finally {
        withContext(NonCancellable) { job.cancelAndJoin() }
      }
      assertFalse(connection.hasObservers())
      assertEquals(0, bluetooth.subscriptionCount.value)
      assertEquals(0, phone.deviceTiming.subscriptionCount.value)
    }
  }

  private fun withProfiles(test: suspend Fixture.() -> Unit) = runBlocking {
    val app = ApplicationProvider.getApplicationContext<IcyLyricsApplication>()
    val file = "test_car_timing_" + UUID.randomUUID()
    val prefs = app.getSharedPreferences(file, Context.MODE_PRIVATE)
    try {
      withContext(Dispatchers.Main.immediate) {
        withTimeout(10_000) { Fixture(app, prefs).test() }
      }
    } finally {
      prefs.edit(commit = true) { clear() }
      app.deleteSharedPreferences(file)
    }
  }
}
