package com.icy.lyrics

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import android.widget.Toast
import androidx.car.app.connection.CarConnection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icy.lyrics.androidauto.ACTION_PREVIEW_CAR_SCREEN
import com.icy.lyrics.androidauto.CarLaunchCheck
import com.icy.lyrics.androidauto.CarProfileStore
import com.icy.lyrics.androidauto.CarTimingBackend
import com.icy.lyrics.androidauto.CarTimingEntry
import com.icy.lyrics.androidauto.carBluetoothDevices
import com.icy.lyrics.androidauto.IcyLyricsCarActivity
import com.icy.lyrics.androidauto.passenger.LinkState
import com.icy.lyrics.androidauto.passenger.PassengerActivity
import com.icy.lyrics.androidauto.passenger.PassengerShareService
import com.icy.lyrics.controller.AndroidMobileBackend
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.SettingsCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

private const val AUTO_PACKAGE = "com.google.android.projection.gearhead"

internal fun AndroidMobileBackend.forPlayback(
  app: Application, scope: CoroutineScope, bluetoothAccess: StateFlow<Boolean>,
) = CarTimingBackend(
  this, scope, CarProfileStore(app.getSharedPreferences("android_auto_timing", Context.MODE_PRIVATE)),
  CarConnection(app).type, bluetoothAccess,
) { carBluetoothDevices(app) }

internal const val editionName = "GitHub"

internal fun distributionTab(): PhoneTab = PhoneTab(
  "edition", "Android Auto", "Cars & passengers", Icons.Rounded.DirectionsCar, Color(0xFF86D6FF),
) {
  item { AndroidAutoSettings() }
  item { DistributionTimingEntry() }
  item { PassengerSettings() }
}

@Composable
internal fun DistributionTimingEntry() {
  val model = (LocalContext.current.applicationContext as IcyLyricsApplication).container.phoneViewModel
  SettingsCard("Car timing") { CarTimingEntry(model) }
}

@Composable
internal fun DistributionAboutEntry() {
  SettingsCard(editionLabel) { IcyText("Android Auto included", color = MaterialTheme.colorScheme.primary) }
}

@Composable
private fun AndroidAutoSettings() {
  val context = LocalContext.current
  val model = (context.applicationContext as IcyLyricsApplication).container.phoneViewModel
  var showSetup by rememberSaveable { mutableStateOf(false) }
  val type by model.playbackBackend.connectionType.collectAsStateWithLifecycle()

  SettingsCard("Car display") {
    IcyText(
      "Android Auto included",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.primary,
    )
    IcyText(
      when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM ->
          "The car screen requires Android 15 or newer on your phone."
        type == CarConnection.CONNECTION_TYPE_PROJECTION -> "Connected to Android Auto"
        type == -1 -> "Checking Android Auto connection…"
        else -> "Android Auto disconnected"
      },
      style = MaterialTheme.typography.bodyMedium,
    )
    IcyText(
      "While parked, open Icy Lyrics from the full app grid. Tap either edge to switch views. Your car layout is remembered across connections.",
      style = MaterialTheme.typography.bodyMedium,
      color = Color.White.copy(alpha = 0.78f),
    )
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      Button(onClick = {
        context.startActivity(Intent(context, IcyLyricsCarActivity::class.java).setAction(ACTION_PREVIEW_CAR_SCREEN))
      }) { IcyText("Preview car screen") }
      TextButton(onClick = { showSetup = !showSetup }) {
        IcyText(if (showSetup) "Hide setup" else "Missing in car?")
      }
    }
    if (showSetup) CarLaunchHelp(type)
  }
}

@Composable
private fun PassengerSettings() {
  val context = LocalContext.current
  SettingsCard("Passenger display") {
    val link by PassengerShareService.status.collectAsStateWithLifecycle()
    IcyText(
      "Share a live copy of the player with a passenger’s Android device over Bluetooth. Set up while parked.",
      style = MaterialTheme.typography.bodyMedium,
      color = Color.White.copy(alpha = 0.78f),
    )
    if (link == LinkState.Sharing || link == LinkState.Connecting || link is LinkState.Check) {
      TextButton(onClick = { PassengerShareService.stop(context) }) { IcyText("Stop sharing") }
    }
    Button(onClick = { context.startActivity(Intent(context, PassengerActivity::class.java)) }) {
      IcyText("Open passenger display")
    }
  }
}

@Composable
private fun CarLaunchHelp(connectionType: Int) {
  val context = LocalContext.current
  val platform = LocalIcyUiPlatform.current
  val check = remember(context) { CarLaunchCheck(context) }
  var last by remember(check) { mutableStateOf(check.last()) }
  var host by remember { mutableStateOf<String?>(null) }
  DisposableEffect(check) {
    val unsubscribe = check.observe { last = it }
    onDispose { unsubscribe() }
  }
  LifecycleResumeEffect(context) {
    host = try {
      context.packageManager.getPackageInfo(AUTO_PACKAGE, PackageManager.PackageInfoFlags.of(0)).versionName
    } catch (_: PackageManager.NameNotFoundException) {
      null
    }
    onPauseOrDispose {}
  }

  IcyText("Car launch check", fontWeight = FontWeight.Bold)
  IcyText(
    "Android ${Build.VERSION.RELEASE}  ·  Android Auto ${host ?: "not found"}",
    style = MaterialTheme.typography.bodySmall,
    color = Color.White.copy(alpha = 0.78f),
  )
  val result = last
  val message = when {
    result == null -> "No car launch recorded. Open Icy Lyrics from the car’s app grid while parked. The phone preview doesn’t count."
    result.drewFrame -> "Icy Lyrics drew a frame for the car display."
    else -> "Icy Lyrics opened on the car display. No frame confirmed yet."
  }
  IcyText(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
  if (result != null) {
    val time = DateUtils.formatDateTime(context, result.startedAt,
      DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
    IcyText("Last launch · $time", style = MaterialTheme.typography.bodySmall)
    if (result.width > 0 && result.height > 0) {
      IcyText("Car window · ${result.width} × ${result.height} px", style = MaterialTheme.typography.bodySmall)
    }
    result.stoppedAt?.let { end ->
      val stopped = DateUtils.formatDateTime(context, end, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
      IcyText("Screen stopped · $stopped", style = MaterialTheme.typography.bodySmall)
      IcyText("This can happen when you switch apps, unplug or leave Park. Reopen Icy Lyrics from the grid when parked.",
        style = MaterialTheme.typography.bodyMedium)
    }
  }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    TextButton(onClick = {
      // Include the absence of a launch too. The phone can be connected even
      // when Android Auto never offered a window to the app.
      platform.copyDiagnostics(carCheckText(
        host, connectionType, check.last(), System.currentTimeMillis(),
      ))
    }) { IcyText("Copy car check") }
    if (result != null) TextButton(onClick = check::reset) { IcyText("Reset launch check") }
  }
  IcyText("If the car says unavailable", fontWeight = FontWeight.Bold)
  IcyText(
    "1. Disconnect Android Auto and open this GitHub app on your phone. Reconnect while parked. " +
      "An old media shortcut can survive an update. Use the full app grid.\n\n" +
      "2. If the check stays empty, try another parked app such as GameSnacks. " +
      "If both are greyed out, check that the head unit recognizes Park.\n\n" +
      "3. If only Icy Lyrics is missing, update Android Auto and check Customize launcher.",
    style = MaterialTheme.typography.bodyMedium,
  )
  Button(onClick = { context.openAutoSettings() }) { IcyText("Open Android Auto settings") }
  IcyText(
    "For a sideloaded GitHub APK, Android Auto may require Unknown sources. In Android Auto settings, " +
      "tap Version, then tap Version and permission info 10 times. Confirm developer mode. " +
      "Go to ⋮ → Developer settings → Unknown sources and reconnect. " +
      "This also allows other sideloaded apps. Only install apps you trust.",
    style = MaterialTheme.typography.bodyMedium,
    color = Color.White.copy(alpha = 0.78f),
  )
}

/** Only public version numbers, current connection and the most recent launch.
 * Don't equate a stop with driving, or an old launch with the current connection. */
internal fun carCheckText(
  host: String?,
  connectionType: Int,
  last: CarLaunchCheck.Result?,
  now: Long,
  androidRelease: String = Build.VERSION.RELEASE,
): String = buildString {
  append("Icy Lyrics GitHub ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
  if (BuildConfig.TEST_BUILD_LABEL.isNotBlank()) append(" · ${BuildConfig.TEST_BUILD_LABEL}")
  appendLine()
  appendLine("Android $androidRelease · Android Auto ${host ?: "not found"}")
  appendLine(when (connectionType) {
    CarConnection.CONNECTION_TYPE_PROJECTION -> "Projection connected now"
    CarConnection.CONNECTION_TYPE_NOT_CONNECTED -> "Projection disconnected now"
    else -> "Projection status unknown"
  })
  if (last == null) {
    append("No projected launch recorded")
  } else {
    val age = now - last.startedAt
    appendLine(if (age >= 0) "Last projected launch ${age / 1000}s ago" else "Last projected launch time unknown")
    if (last.width > 0 && last.height > 0) appendLine("Car window ${last.width} × ${last.height} px")
    appendLine(if (last.drewFrame) "First frame submitted" else "No frame confirmed")
    val stop = last.stoppedAt
    append(when {
      stop == null -> "No stop recorded"
      stop < last.startedAt -> "Screen stopped"
      else -> "Screen stopped after ${stop - last.startedAt} ms"
    })
  }
}

private fun Context.openAutoSettings() {
  try {
    startActivity(Intent("com.android.settings.action.SETTINGS").setPackage(AUTO_PACKAGE))
    return
  } catch (_: ActivityNotFoundException) {
    // Some versions only expose the system Settings entry.
  } catch (_: SecurityException) {
    // Manufacturer-restricted settings screens may not be exported.
  }
  Toast.makeText(this, "Search your phone’s Settings for Android Auto.", Toast.LENGTH_LONG).show()
}
