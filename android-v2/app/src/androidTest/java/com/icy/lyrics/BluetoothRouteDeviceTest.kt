package com.icy.lyrics

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icy.lyrics.core.platform.timing.BluetoothDeviceKeyFactory
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import com.icy.lyrics.core.platform.timing.BluetoothRouteMonitor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt in only on a disposable emulator with two paused A2DP sinks named Studio Buds.
 * Start with Bluetooth access off. Pass -e icyBluetoothLab A or B for the active
 * netsim sink. The harness resets permission between runs (revoking kills the app).
 */
@RunWith(AndroidJUnit4::class)
class BluetoothRouteDeviceTest {
  @Test fun firstGrantFindsTheActiveHeadsetEvenWithAnAlreadyCachedAudioPort() = runBlocking {
    val sink = InstrumentationRegistry.getArguments().getString("icyBluetoothLab")
    assumeTrue((sink == "A" || sink == "B") && Build.HARDWARE.startsWith("ranchu") && Build.VERSION.SDK_INT >= 34)
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext.applicationContext
    val permission = Manifest.permission.BLUETOOTH_CONNECT
    assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(permission))
    val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
    // Android 16 can return an empty list of media devices even after the grant
    // if the app first queried the audio service while access was denied.
    audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val monitor = BluetoothRouteMonitor(context)
    val initial = CompletableDeferred<BluetoothRoute?>()
    val ready = CompletableDeferred<BluetoothRoute>()
    val observed = mutableListOf<BluetoothRoute?>()
    val collector = launch(Dispatchers.Main) {
      monitor.activeRoute.collect { route ->
        observed.add(route)
        initial.complete(route)
        if (route != null) ready.complete(route)
      }
    }
    val expected = BluetoothDeviceKeyFactory.create(
      if (sink == "A") "DA:4C:10:DE:00:00" else "DA:4C:10:DE:00:01",
      AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Studio Buds",
    )
    try {
      assertNull(withTimeout(5_000) { initial.await() })
      instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
      monitor.refreshPermission()
      val route = withTimeout(5_000) { ready.await() }
      assertEquals(BluetoothIdentityKind.ADDRESS_HASH, route.identityKind)
      assertEquals(expected, route.deviceKey)
      assertEquals("Studio Buds · ${expected.takeLast(4).uppercase()}", route.displayName)
      // A resume and the subsequent audio-policy confirmation must not drop the route.
      monitor.refreshPermission()
      delay(1_500)
    } finally {
      collector.cancelAndJoin()
    }
    assertEquals(listOf(null, expected), observed.map { it?.deviceKey })
  }
}
