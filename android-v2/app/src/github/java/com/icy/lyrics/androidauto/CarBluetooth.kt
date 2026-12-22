package com.icy.lyrics.androidauto

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.icy.lyrics.core.platform.timing.BluetoothDeviceKeyFactory
import com.icy.lyrics.hasPhoneBluetoothPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

internal data class CarBluetoothDevice(val key: String, val label: String, val connected: Boolean)

private val addressFormat = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")
private val addressInName = Regex("(?i)(?:[0-9a-fx*]{2}[:-]?){5}[0-9a-fx*]{2}")
private val hiddenAddresses = setOf("00:00:00:00:00:00", "02:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")
private const val UNKNOWN_DEVICE = "Bluetooth device"

private fun deviceKey(address: String?): String? {
  val valid = address?.trim()?.uppercase() ?: return null
  if (!addressFormat.matches(valid) || valid in hiddenAddresses) return null
  return BluetoothDeviceKeyFactory.create(valid, 0, "")
}

internal fun pairedCarDevice(address: String?, alias: String?, name: String?): CarBluetoothDevice? {
  val key = deviceKey(address) ?: return null
  val label = listOfNotNull(alias, name).map { it.trim() }.firstOrNull {
    it.isNotEmpty() && !it.equals("Phone", true) && !it.equals("This phone", true) &&
      !it.equals("Bluetooth", true) && !it.equals(UNKNOWN_DEVICE, true) && !addressInName.containsMatchIn(it)
  } ?: UNKNOWN_DEVICE
  return CarBluetoothDevice(key, label, connected = false)
}

internal fun carBluetoothChoices(
  paired: List<CarBluetoothDevice>,
  profileKeys: List<List<String>>,
): List<CarBluetoothDevice> {
  val connected = profileKeys.flatten().toSet()
  val groups = paired.distinctBy { it.key }.groupBy { it.label.lowercase() }
  return groups.values.flatMap { group ->
    // Keep the same short suffix as the phone, extending it only for a collision.
    var suffix = 4
    while (suffix < 16 && group.distinctBy { it.key.takeLast(suffix) }.size < group.size) suffix += 2
    group.map { device ->
      val label = if (group.size == 1 && !device.label.equals(UNKNOWN_DEVICE, true)) device.label
      else "${device.label} · ${device.key.takeLast(suffix).uppercase()}"
      device.copy(label = label, connected = device.key in connected)
    }
  }.sortedWith(compareByDescending<CarBluetoothDevice> { it.connected }.thenBy { it.label.lowercase() })
}

/** The car's hands-free connection can remain active even with music routed over USB or Wi-Fi. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun carBluetoothDevices(context: Context): Flow<List<CarBluetoothDevice>> {
  val app = context.applicationContext
  val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return flowOf(emptyList())
  return carProfileChanges(app, adapter).conflate().transformLatest { profiles ->
    emit(withContext(Dispatchers.IO) { readCarDevices(app, adapter, profiles) })
    // A profile service's device list may settle shortly after the broadcast.
    delay(450)
    emit(withContext(Dispatchers.IO) { readCarDevices(app, adapter, profiles) })
  }.distinctUntilChanged()
}

@SuppressLint("MissingPermission") // Recheck access around the IPC calls in case permission changes.
private fun readCarDevices(
  app: Context,
  adapter: BluetoothAdapter,
  profiles: List<BluetoothProfile>,
): List<CarBluetoothDevice> {
  if (!app.hasPhoneBluetoothPermission()) return emptyList()
  val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
  val paired = bonded.mapNotNull { device ->
    pairedCarDevice(device.address, runCatching { device.alias }.getOrNull(), runCatching { device.name }.getOrNull())
  }
  val keys = profiles.map { profile ->
    runCatching { profile.connectedDevices }.getOrNull().orEmpty().mapNotNull { deviceKey(it.address) }
  }
  return if (app.hasPhoneBluetoothPermission()) carBluetoothChoices(paired, keys) else emptyList()
}

// Registration, service callbacks and teardown all run on the main looper. Keep disconnected
// proxies until cancellation, since the services reconnect when the user turns Bluetooth back on.
private fun carProfileChanges(app: Context, adapter: BluetoothAdapter): Flow<List<BluetoothProfile>> =
  callbackFlow<List<BluetoothProfile>> {
    if (!app.hasPhoneBluetoothPermission()) {
      trySend(emptyList())
      close()
      return@callbackFlow
    }
    val proxies = mutableMapOf<Int, BluetoothProfile>()
    val ready = mutableSetOf<Int>()
    val requested = mutableSetOf<Int>()
    var stopped = false
    fun refresh() { trySend(ready.mapNotNull { proxies[it] }) }
    fun release(type: Int, proxy: BluetoothProfile) {
      runCatching { adapter.closeProfileProxy(type, proxy) }
    }
    val listener = object : BluetoothProfile.ServiceListener {
      override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
        if (stopped) return release(profile, proxy)
        val old = proxies.put(profile, proxy)
        if (old != null && old !== proxy) release(profile, old)
        ready.add(profile)
        refresh()
      }

      override fun onServiceDisconnected(profile: Int) {
        ready.remove(profile)
        refresh()
      }
    }
    fun requestProfiles() {
      // Binding before Bluetooth is on can leave an undelivered proxy that cannot
      // be closed until a future power cycle. Retry failed requests when it turns on.
      if (stopped || !app.hasPhoneBluetoothPermission() || !runCatching { adapter.isEnabled }.getOrDefault(false)) return
      for (type in listOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP)) {
        if (type !in requested && runCatching { adapter.getProfileProxy(app, listener, type) }.getOrDefault(false)) {
          requested.add(type)
        }
      }
    }
    val changes = object : BroadcastReceiver() {
      // Broadcasts only trigger a fresh query. Never trust an identity supplied in extras.
      override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) requestProfiles()
        refresh()
      }
    }
    val filter = IntentFilter().apply {
      addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
      addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
      addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
      addAction(BluetoothDevice.ACTION_ALIAS_CHANGED)
      addAction(BluetoothDevice.ACTION_NAME_CHANGED)
      addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
    }
    runCatching {
      ContextCompat.registerReceiver(
        app, changes, filter, Manifest.permission.BLUETOOTH_CONNECT, null, ContextCompat.RECEIVER_EXPORTED,
      )
    }
    requestProfiles()
    refresh()
    awaitClose {
      stopped = true
      runCatching { app.unregisterReceiver(changes) }
      proxies.forEach { (type, proxy) -> release(type, proxy) }
      proxies.clear()
      ready.clear()
    }
  }.flowOn(Dispatchers.Main.immediate)
