package com.icy.lyrics.androidauto

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.car.app.connection.CarConnection
import com.icy.lyrics.controller.MobileBackend
import com.icy.lyrics.core.platform.settings.SettingsDefaults
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import com.icy.lyrics.core.platform.timing.EffectiveTimingOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class CarProfile(
  val id: String,
  val name: String,
  val link: String? = null,
  val offsetMs: Int? = null,
) {
  // A car can have a different delay in projection and ordinary Bluetooth mode.
  val route get() = BluetoothRoute("car:$id", "Android Auto · $name", 0, BluetoothIdentityKind.NAMED_PROFILE)
}

internal data class CarSelection(
  val profiles: List<CarProfile> = emptyList(),
  val projected: Boolean = false,
  val manualId: String? = null,
  val connected: Set<String> = emptySet(),
) {
  val matches get() = profiles.filter { it.link != null && it.link in connected }
  val active: CarProfile? get() = when {
    !projected -> null
    manualId != null -> profiles.find { it.id == manualId }
    else -> matches.singleOrNull()
  }

  fun projection(connected: Boolean) = copy(projected = connected, manualId = manualId.takeIf { connected })
  fun select(id: String?) = copy(manualId = id?.takeIf { projected && profiles.any { profile -> profile.id == id } })

  fun update(car: CarProfile): CarSelection {
    val name = car.name.trim()
    require(car.id.isNotBlank() && name.isNotEmpty() && name.length <= 48)
    require(profiles.none { it.id != car.id && it.name.equals(name, ignoreCase = true) })
    require(car.link == null || profiles.none { it.id != car.id && it.link == car.link })
    val entry = car.copy(name = name, offsetMs = car.offsetMs?.bounded())
    return copy(profiles = if (profiles.none { it.id == car.id }) profiles + entry
      else profiles.map { if (it.id == car.id) entry else it })
  }

  fun remove(id: String) = copy(profiles = profiles.filterNot { it.id == id }, manualId = manualId?.takeUnless { it == id })
  fun adjust(id: String, value: Int?) = copy(profiles = profiles.map {
    if (it.id == id) it.copy(offsetMs = value?.bounded()) else it
  })
  private fun Int.bounded() = coerceIn(SettingsDefaults.MIN_TIMING_OFFSET_MS, SettingsDefaults.MAX_TIMING_OFFSET_MS)
}

/** Only profiles survive a restart. No previous session, Bluetooth address or display ID is persisted. */
internal class CarProfileStore(private val prefs: SharedPreferences) {
  fun read(): CarSelection = runCatching {
    Json.decodeFromString<List<CarProfile>>(prefs.getString("profiles", null) ?: "[]")
      .fold(CarSelection()) { selection, car -> selection.update(car) }
  }.getOrDefault(CarSelection())

  fun write(profiles: List<CarProfile>) {
    prefs.edit { putString("profiles", Json.encodeToString(profiles)) }
  }
}

/** Owned by the shared phone session, including when only the car or floating player is open. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CarTimingBackend(
  private val base: MobileBackend,
  scope: CoroutineScope,
  private val store: CarProfileStore,
  connection: LiveData<Int>,
  val access: StateFlow<Boolean>,
  private val devices: () -> Flow<List<CarBluetoothDevice>>,
) : MobileBackend by base {
  private val current = MutableStateFlow(store.read())
  val selection = current.asStateFlow()
  val connectionType = MutableStateFlow(-1)
  private val paired = MutableStateFlow<List<CarBluetoothDevice>>(emptyList())
  val choices = paired.asStateFlow()
  private val pickerOpen = MutableStateFlow(false)
  private val ordinary = base.deviceTiming.shareIn(scope, SharingStarted.Eagerly, replay = 1)

  init {
    scope.launch {
      val observer = Observer<Int> { type ->
        connectionType.value = type
        current.value = current.value.projection(type == CarConnection.CONNECTION_TYPE_PROJECTION)
      }
      connection.observeForever(observer)
      try {
        awaitCancellation()
      } finally {
        connection.removeObserver(observer)
      }
    }
    scope.launch {
      combine(selection, pickerOpen, access) { state, picker, allowed ->
        allowed && (picker || (state.projected && state.profiles.any { it.link != null }))
      }.distinctUntilChanged().flatMapLatest { observe ->
        if (observe) devices() else flowOf(emptyList())
      }.collect { paired.value = it }
    }
    scope.launch {
      // The Bluetooth media route can also confirm a stereo if hands-free is unavailable.
      // Keep selection and playback on the same evidence, including permission changes.
      combine(paired, ordinary, access) { list, timing, allowed ->
        if (!allowed) emptySet() else buildSet {
          list.filter { it.connected }.forEach { add(it.key) }
          timing.route?.takeIf { it.identityKind == BluetoothIdentityKind.ADDRESS_HASH }?.let { add(it.deviceKey) }
        }
      }.distinctUntilChanged().collect { keys ->
        current.value = current.value.copy(connected = keys)
      }
    }
  }

  override val deviceTiming: Flow<EffectiveTimingOffset> = combine(
    ordinary, selection, base.settings.map { it.globalTimingOffsetMs }.distinctUntilChanged(),
  ) { normal, state, global ->
    val profile = state.active
    if (profile == null) normal else EffectiveTimingOffset(
      profile.offsetMs ?: global, profile.route, profile.offsetMs != null,
    )
  }.distinctUntilChanged()

  override suspend fun setDeviceTiming(route: BluetoothRoute, value: Int?) {
    if (route.identityKind != BluetoothIdentityKind.NAMED_PROFILE) return base.setDeviceTiming(route, value)
    adjust(route.deviceKey.removePrefix("car:"), value)
  }

  fun observePicker(open: Boolean) { pickerOpen.value = open }
  fun select(id: String?) { current.value = current.value.select(id) }
  fun save(car: CarProfile) = persist(current.value.update(car))
  fun remove(id: String) = persist(current.value.remove(id))
  fun adjust(id: String, offsetMs: Int?) = persist(current.value.adjust(id, offsetMs))

  private fun persist(next: CarSelection) {
    if (next.profiles != current.value.profiles) store.write(next.profiles)
    current.value = next
  }
}
