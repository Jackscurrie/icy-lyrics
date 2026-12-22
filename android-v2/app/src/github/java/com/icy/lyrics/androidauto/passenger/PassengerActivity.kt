package com.icy.lyrics.androidauto.passenger

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Phonelink
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.icy.lyrics.IcyLyricsApplication
import com.icy.lyrics.androidauto.CarControls
import com.icy.lyrics.androidauto.CarScreen
import com.icy.lyrics.androidauto.passenger.PassengerProtocol.Action
import com.icy.lyrics.hasPhoneBluetoothPermission
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.icyColors
import com.icy.lyrics.ui.icyTypography
import com.icy.lyrics.ui.rememberAndroidIcyUiPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class Role { HOST, PASSENGER, SAMPLE }
private val muted = Color(0xFFB7C9D6)

/** Handset or tablet only. Launching the shortcut never opens a Bluetooth
 * socket, asks for a permission, or attaches to the local playback session. */
class PassengerActivity : ComponentActivity() {
  private var viewer by mutableStateOf<LinkState>(LinkState.Idle)
  private var session: PassengerSession? = null
  private var job: Job? = null
  private val app get() = (application as IcyLyricsApplication).container

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (display?.displayId != Display.DEFAULT_DISPLAY) {
      finish()
      return
    }
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    setContent {
      CompositionLocalProvider(LocalIcyUiPlatform provides rememberAndroidIcyUiPlatform()) {
        MaterialTheme(colorScheme = icyColors(), typography = icyTypography()) {
          PassengerDisplay()
        }
      }
    }
  }

  override fun onStop() {
    if (!isChangingConfigurations) closeViewer()
    super.onStop()
  }

  private fun closeViewer() {
    val current = session ?: return
    session = null
    current.close()
    job?.cancel()
    viewer = LinkState.Idle
  }

  private fun join(device: BluetoothDevice) {
    viewer = LinkState.Connecting
    lateinit var guest: PassengerSession
    guest = PassengerSession(device) { next ->
      lifecycleScope.launch { if (session === guest) viewer = next }
    }
    session = guest
    job = lifecycleScope.launch {
      try {
        guest.join()
      } catch (_: CancellationException) {
        // Closed here, or the confirmation expired.
      } catch (_: Exception) {
        // No device names, track data or exception text in logs or UI.
      } finally {
        if (session === guest) {
          session = null
          viewer = LinkState.Ended(
            if (viewer is LinkState.Viewing) "Sharing ended. You can reconnect when the other phone is ready."
            else "Couldn’t connect. Start sharing on the other phone first, then try again.",
          )
        }
      }
    }
  }

  @SuppressLint("MissingPermission")
  @Composable
  private fun PassengerDisplay() {
    val host by PassengerShareService.status.collectAsStateWithLifecycle()
    val sharing = host !is LinkState.Ended && host != LinkState.Idle
    val link = if (viewer != LinkState.Idle) viewer else host
    var role by remember { mutableStateOf<Role?>(null) }
    var controls by remember { mutableStateOf(false) }
    var hasAccess by remember { mutableStateOf(false) }
    var permission by remember { mutableStateOf(false) }
    var post by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var bluetooth by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var confirmed by remember(link) { mutableStateOf(false) }

    fun refresh() {
      hasAccess = app.mediaTracker.hasNotificationAccess()
      permission = hasPhoneBluetoothPermission()
      post = PassengerShareService.canShowStop(this)
      if (!permission) {
        devices = emptyList()
        return
      }
      try {
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        bluetooth = adapter?.isEnabled == true
        devices = if (bluetooth) adapter?.bondedDevices.orEmpty().sortedBy { it.name } else emptyList()
      } catch (_: SecurityException) {
        permission = false
        devices = emptyList()
      }
    }
    LifecycleResumeEffect(Unit) { refresh(); onPauseOrDispose {} }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      rejected = !it
      refresh()
    }
    fun reset() {
      if (viewer != LinkState.Idle) {
        closeViewer()
        viewer = LinkState.Idle
      } else if (host != LinkState.Idle) PassengerShareService.stop(this)
      role = null
      controls = false
      rejected = false
    }
    val active = link !is LinkState.Ended && link != LinkState.Idle
    if (link is LinkState.Viewing && link.state != null) {
      Player(link)
      return
    }
    fun back() {
      when {
        link == LinkState.Sharing -> finish()
        active || role != null || link is LinkState.Ended -> reset()
        else -> finish()
      }
    }
    BackHandler { back() }
    SetupPage(::back) {
      when (link) {
        is LinkState.Viewing -> {
          Heading("Connected", "Start a song on the sharing phone. Lyrics will appear here automatically.")
          Button(onClick = ::reset) { IcyText("Disconnect") }
        }
        is LinkState.Check -> {
          Heading("Check the code", "Only continue if the same four digits appear on both devices.")
          IcyText(link.code.toString(), color = MaterialTheme.colorScheme.primary,
            fontSize = 60.sp, letterSpacing = 8.sp, fontWeight = FontWeight.Bold)
          if (confirmed) IcyText("Waiting for the other device…", color = muted)
          else Button(onClick = {
            confirmed = true
            link.approval.complete(Unit)
          }) { IcyText("Codes match") }
          TextButton(onClick = ::reset) { IcyText("Cancel") }
        }
        LinkState.Sharing -> {
          Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(46.dp))
          Heading("Connected", "The passenger can switch views on their screen. Sharing continues when you leave Icy Lyrics.")
          Button(onClick = ::finish) { IcyText("Done") }
          TextButton(onClick = ::reset) { IcyText("Stop sharing") }
        }
        LinkState.Connecting -> {
          Heading(if (sharing) "Ready to share" else "Connecting…",
            if (sharing) "On the passenger device, open Passenger display, choose Join as passenger and tap this phone. You have 90 seconds."
            else "Keep this screen open while the other phone connects.")
          Button(onClick = ::reset) { IcyText("Cancel") }
        }
        is LinkState.Ended -> {
          Heading("Disconnected", link.message)
          Button(onClick = ::reset) { IcyText("Back to setup") }
        }
        LinkState.Idle -> {
          val choice = role
          when {
            choice == null -> {
              Heading("Passenger display", "Follow the song on a second Android screen. Pair both devices in Bluetooth settings while parked.")
              Option(Icons.Rounded.CastConnected, "Share from this phone", "Use the music already playing here.") { role = Role.HOST }
              Option(Icons.Rounded.Phonelink, "Join as passenger", "See the player without signing into Spotify.") { role = Role.PASSENGER }
              Option(Icons.Rounded.MusicNote, "Share a sample song", "Try the connection with silent, timed lyrics.") { role = Role.SAMPLE }
              IcyText("For a passenger’s own device, away from the driver’s view.", color = muted,
                style = MaterialTheme.typography.bodyMedium)
            }
            choice == Role.HOST && !hasAccess -> {
              Heading("Allow now playing access", "Icy Lyrics needs notification access on the phone playing music. You can also try the sample song without it.")
              Button(onClick = { startActivity(app.mediaTracker.notificationAccessIntent()) }) { IcyText("Open notification access") }
            }
            !permission || (choice != Role.PASSENGER && !post) -> {
              val nearby = !permission
              Heading(if (nearby) "Nearby devices" else "Sharing notification",
                if (nearby) "Allow Icy Lyrics to connect to a Bluetooth device you’ve already paired. It won’t scan for devices."
                else "Allow notifications so you can stop sharing from the notification shade, even with Spotify open.")
              Button(onClick = {
                if (rejected) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                  "package:$packageName".toUri()))
                else request.launch(if (nearby) Manifest.permission.BLUETOOTH_CONNECT else Manifest.permission.POST_NOTIFICATIONS)
              }) { IcyText(if (rejected) "Open app settings" else "Continue") }
            }
            else -> {
              val joining = choice == Role.PASSENGER
              Heading(if (joining) "Choose the sharing phone" else "Choose a passenger",
                when {
                  !bluetooth -> "Turn on Bluetooth and pair the two Android devices first."
                  devices.isEmpty() -> "Pair your phones in Bluetooth settings, then come back here."
                  joining -> "Start sharing on the other phone first. Tap its name here, then compare the codes."
                  choice == Role.SAMPLE -> "Only the silent sample song will be shared. Try the playback buttons on the other device."
                  else -> "Share current and upcoming titles, artists, covers, lyrics and timing until you stop. Audio stays here."
                })
              if (choice == Role.HOST && devices.isNotEmpty()) {
                Row(
                  Modifier.fillMaxWidth().toggleable(value = controls,
                    role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { controls = it }),
                  verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                  IcyText("Let the passenger play, pause, skip and seek", Modifier.weight(1f), color = Color.White)
                  Switch(checked = controls, onCheckedChange = null)
                }
              }
              for (device in devices) {
                val name = try { device.alias ?: device.name } catch (_: SecurityException) { null }
                Option(Icons.Rounded.Bluetooth, name ?: "Paired device", "Bluetooth · •• " + device.address.takeLast(5)) {
                  if (joining) join(device) else {
                    PassengerShareService.start(this, device.address, choice == Role.SAMPLE, controls)
                    // Stopping from the notification must also clear opt-in to remote control.
                    controls = false
                    role = null
                  }
                }
              }
              TextButton(onClick = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { IcyText("Bluetooth settings") }
            }
          }
        }
      }
    }
  }

  @Composable
  private fun Player(link: LinkState.Viewing) {
    var leave by remember { mutableStateOf(false) }
    val canControl = link.controls
    val transport = remember(canControl) {
      val readOnly = Toast.makeText(this, "View only · Playback is controlled on the sharing phone", Toast.LENGTH_SHORT)
      fun send(action: Action, position: Long = 0) {
        if (canControl) session?.send(action, position) else readOnly.show()
      }
      CarControls({ send(Action.TOGGLE) }, { send(Action.PREVIOUS) }, { send(Action.NEXT) }, { send(Action.SEEK, it) }, {})
    }
    DisposableEffect(Unit) {
      val bars = WindowCompat.getInsetsController(window, window.decorView)
      bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      bars.hide(WindowInsetsCompat.Type.systemBars())
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      onDispose {
        bars.show(WindowInsetsCompat.Type.systemBars())
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
    BackHandler { leave = true }
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
      BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val portrait = maxHeight > maxWidth
        Box(if (portrait) Modifier.fillMaxWidth().aspectRatio(5f / 3f) else Modifier.fillMaxSize()) {
          CarScreen(requireNotNull(link.state), transport, passenger = true)
        }
        if (portrait) {
          Column(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            IcyText("Turn sideways for full screen", color = muted)
            TextButton(onClick = ::closeViewer) { IcyText("Disconnect") }
          }
        }
      }
    }
    if (leave) AlertDialog(
      onDismissRequest = { leave = false },
      title = { IcyText("Leave passenger display?") },
      text = { IcyText("The music will keep playing on the other phone.") },
      confirmButton = { TextButton(onClick = ::closeViewer) { IcyText("Disconnect") } },
      dismissButton = { TextButton(onClick = { leave = false }) { IcyText("Stay") } },
    )
  }
}

@Composable
private fun SetupPage(back: () -> Unit, content: @Composable () -> Unit) {
  val bg = Brush.verticalGradient(listOf(Color(0xFF102B3F), Color(0xFF09131E), Color(0xFF050A10)))
  Box(Modifier.fillMaxSize().background(bg).windowInsetsPadding(WindowInsets.safeDrawing),
    contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
      .padding(horizontal = 22.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconButton(onClick = back, modifier = Modifier.background(Color.White.copy(alpha = 0.08f), CircleShape)) {
          Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
        }
        IcyText("Icy Lyrics", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
          style = MaterialTheme.typography.titleMedium)
      }
      content()
      Spacer(Modifier.height(8.dp))
    }
  }
}

@Composable
private fun Heading(title: String, body: String) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    IcyText(title, color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    IcyText(body, color = muted, style = MaterialTheme.typography.bodyLarge)
  }
}

@Composable
private fun Option(icon: ImageVector, title: String, details: String, onClick: () -> Unit) {
  Surface(
    onClick = onClick, shape = RoundedCornerShape(22.dp), color = Color(0xFF182B3A), modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(icon, null, Modifier.background(Color(0xFF213F55), CircleShape).padding(11.dp).size(23.dp),
        tint = MaterialTheme.colorScheme.primary)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        IcyText(title, color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
        IcyText(details, color = muted, style = MaterialTheme.typography.bodyMedium)
      }
      Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = muted)
    }
  }
}
