package com.icy.lyrics.core.platform.timing

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.os.Build
import androidx.core.content.ContextCompat
import com.icy.lyrics.core.platform.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Observe music routing without requesting audio focus, starting playback or scanning. */
@OptIn(ExperimentalCoroutinesApi::class)
class BluetoothRouteMonitor(context: Context) {
  private val appContext = context.applicationContext
  private val router = MediaRouter2.getInstance(appContext)
  private val audio = appContext.getSystemService(AudioManager::class.java)
  private val executor = ContextCompat.getMainExecutor(appContext)
  private val permissionRevision = MutableStateFlow(0L)
  private val music = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
    .build()

  val activeRoute: Flow<BluetoothRoute?> = permissionRevision
    .map { hasBluetoothPermission() }
    .distinctUntilChanged()
    .flatMapLatest { allowed ->
      if (!allowed) return@flatMapLatest flowOf<BluetoothRoute?>(null)
      // Recheck the route on resume without tearing down a live profile connection.
      routeChanges().combine(permissionRevision) { profile, _ -> profile }.conflate().transformLatest { profile ->
        emit(withContext(Dispatchers.IO) { selectedOutput(profile) })
        // The audio policy and Bluetooth services can settle in either order.
        // Coalesce event bursts and confirm once, without polling while idle.
        delay(450)
        emit(withContext(Dispatchers.IO) { selectedOutput(profile) })
      }
    }.distinctUntilChanged()

  fun refreshPermission() {
    permissionRevision.update { it + 1L }
  }

  @SuppressLint("MissingPermission") // checked before registration, rechecked on every read
  private fun routeChanges(): Flow<BluetoothA2dp?> = callbackFlow {
    val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
    var profile: BluetoothA2dp? = null
    var connected = false
    fun changed() { trySend(profile.takeIf { connected }) }
    val service = object : BluetoothProfile.ServiceListener {
      override fun onServiceConnected(type: Int, proxy: BluetoothProfile) {
        profile = proxy as? BluetoothA2dp
        connected = true
        if (trySend(profile).isClosed) runCatching { adapter?.closeProfileProxy(type, proxy) }
      }
      override fun onServiceDisconnected(type: Int) {
        // The proxy is owned until close even when Bluetooth is turned off temporarily.
        connected = false
        changed()
      }
    }
    val ports = object : AudioDeviceCallback() {
      override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = changed()
      override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = changed()
    }
    val controller = object : MediaRouter2.ControllerCallback() {
      override fun onControllerUpdated(controller: MediaRouter2.RoutingController) = changed()
    }
    // A controller callback alone doesn't keep the system route list current.
    val routes = object : MediaRouter2.RouteCallback() {
      override fun onRoutesUpdated(routes: MutableList<MediaRoute2Info>) = changed()
    }
    val broadcasts = object : BroadcastReceiver() {
      // A broadcast is only a refresh signal. Never accept an identity from the sender.
      override fun onReceive(context: Context, intent: Intent) = changed()
    }
    val filter = IntentFilter().apply {
      addAction(BluetoothDevice.ACTION_ALIAS_CHANGED)
      addAction(BluetoothDevice.ACTION_NAME_CHANGED)
      addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
      addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
      addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
    }
    val discovery = RouteDiscoveryPreference.Builder(listOf(MediaRoute2Info.FEATURE_LIVE_AUDIO), false).build()
    runCatching { audio?.registerAudioDeviceCallback(ports, null) }
    runCatching { router.registerRouteCallback(executor, routes, discovery) }
    runCatching { router.registerControllerCallback(executor, controller) }
    runCatching {
      ContextCompat.registerReceiver(appContext, broadcasts, filter, bluetoothPermission, null, ContextCompat.RECEIVER_EXPORTED)
    }
    runCatching { adapter?.getProfileProxy(appContext, service, BluetoothProfile.A2DP) }
    changed()
    awaitClose {
      runCatching { audio?.unregisterAudioDeviceCallback(ports) }
      runCatching { router.unregisterControllerCallback(controller) }
      runCatching { router.unregisterRouteCallback(routes) }
      runCatching { appContext.unregisterReceiver(broadcasts) }
      profile?.let { runCatching { adapter?.closeProfileProxy(BluetoothProfile.A2DP, it) } }
    }
  }

  @SuppressLint("MissingPermission")
  private suspend fun selectedOutput(profile: BluetoothA2dp?): BluetoothRoute? {
    if (!hasBluetoothPermission()) return null
    val manager = audio ?: return null
    val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      runCatching { manager.getAudioDevicesForAttributes(music).map { it.asOutput() } }.getOrDefault(emptyList())
    } else emptyList()
    if (current.isNotEmpty() && current.none { it.bluetooth }) return null
    val available = runCatching {
      manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.asOutput() }.filter { it.bluetooth }
    }.getOrDefault(emptyList())
    if (current.isEmpty() && available.isEmpty()) return null
    val selected = runCatching { router.systemController.selectedRoutes.singleOrNull() }.getOrNull()
    val selectedBluetooth = if (Build.VERSION.SDK_INT >= 34 && selected != null) {
      when (selected.type) {
        MediaRoute2Info.TYPE_BLUETOOTH_A2DP, MediaRoute2Info.TYPE_BLE_HEADSET,
        MediaRoute2Info.TYPE_HEARING_AID -> true
        MediaRoute2Info.TYPE_UNKNOWN -> null
        else -> false
      }
    } else null
    // The public Route2 type is unavailable on API 33. Some newer devices also
    // report "Phone" for this app while the legacy live-audio route is Bluetooth.
    val liveBluetooth = if (current.isEmpty() && selectedBluetooth != true) {
      withContext(Dispatchers.Main.immediate) {
        runCatching {
          appContext.getSystemService(MediaRouter::class.java)?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
            ?.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH
        }.getOrDefault(false)
      }
    } else false
    val paired = runCatching {
      appContext.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().map { device ->
        PairedOutput(device.address, runCatching { device.alias }.getOrNull(), runCatching { device.name }.getOrNull())
      }
    }.getOrDefault(emptyList())
    val connected = runCatching { profile?.connectedDevices }.getOrNull().orEmpty()
    val playing = runCatching {
      connected.singleOrNull { profile?.isA2dpPlaying(it) == true }?.address
    }.getOrNull()
    if (!hasBluetoothPermission()) return null
    return resolveBluetoothOutput(current, available, selected?.name?.toString(),
      if (liveBluetooth) true else selectedBluetooth, paired, playing,
      soleConnectedA2dpAddress = connected.singleOrNull()?.address)
  }

  private fun AudioDeviceInfo.asOutput() = MediaOutput(
    type, address, productName?.toString()?.takeUnless { it.equals(Build.MODEL, ignoreCase = true) },
  )

  private val bluetoothPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    Manifest.permission.BLUETOOTH_CONNECT
  } else {
    Manifest.permission.BLUETOOTH
  }
  private fun hasBluetoothPermission(): Boolean =
    ContextCompat.checkSelfPermission(appContext, bluetoothPermission) == PackageManager.PERMISSION_GRANTED
}

@Suppress("FunctionName")
fun BluetoothTimingResolver(
  settings: SettingsRepository,
  timings: DeviceTimingRepository,
  routeMonitor: BluetoothRouteMonitor,
): BluetoothTimingResolver = BluetoothTimingResolver(settings, timings, routeMonitor.activeRoute)
