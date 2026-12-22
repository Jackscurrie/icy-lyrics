package com.icy.lyrics.androidauto.passenger

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.icy.lyrics.IcyLyricsApplication
import com.icy.lyrics.R
import com.icy.lyrics.androidauto.CarControls
import com.icy.lyrics.androidauto.CarSample
import com.icy.lyrics.hasPhoneBluetoothPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Only a user-confirmed passenger session may outlive the phone screen.
 * The projected activity never owns this connection. No retries or restart. */
class PassengerShareService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var link: PassengerSession? = null
  private var sample: CarSample? = null
  private val app get() = (application as IcyLyricsApplication).container

  override fun onBind(intent: Intent?): IBinder? = null

  @SuppressLint("MissingPermission")
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action != SHARE) {
      finishLink()
      return START_NOT_STICKY
    }
    if (link != null) return START_NOT_STICKY
    try {
      val demo = intent.getBooleanExtra(DEMO, false)
      val controls = demo || intent.getBooleanExtra(CONTROL, false)
      if (!hasPhoneBluetoothPermission() || !canShowStop(this) || (!demo && !app.mediaTracker.hasNotificationAccess())) {
        finishLink("Check Nearby devices and notifications on the sharing phone.")
        return START_NOT_STICKY
      }
      val adapter = requireNotNull(getSystemService(BluetoothManager::class.java).adapter)
      val selected = adapter.bondedDevices.single { it.address == intent.getStringExtra(ADDRESS) }
      lateinit var session: PassengerSession
      session = PassengerSession(selected) { next ->
        scope.launch {
          if (link !== session) return@launch
          state.value = next
          if (next == LinkState.Sharing) {
            sample?.let { song ->
              song.transport.reload()
              sharedSample.value = song
            }
            try {
              showStatus(if (demo) "Sharing the sample song"
                else if (controls) "Sharing lyrics and playback controls" else "Sharing lyrics · View only")
            } catch (_: RuntimeException) {
              finishLink("Check Bluetooth and notifications before sharing again.")
            }
          }
        }
      }
      link = session
      state.value = LinkState.Connecting
      showStatus("Waiting for a passenger to connect")
      scope.launch {
        try {
          if (demo) {
            val song = CarSample(applicationContext)
            sample = song
            val loop = launch { song.loop() }
            try {
              session.share(adapter, song.state, song.transport) { hasPhoneBluetoothPermission() && canShowStop(this@PassengerShareService) }
            } finally {
              loop.cancel()
            }
          } else {
            app.acquirePhoneSession().use { lease ->
              val model = lease.viewModel
              model.refreshPermissions(hasPhoneBluetoothPermission())
              val transport = if (controls) CarControls(
                model::playPause, model::previous, model::next, model::seekTo, {},
              ) else null
              session.share(adapter, model.state, transport) {
                hasPhoneBluetoothPermission() && canShowStop(this@PassengerShareService) && app.mediaTracker.hasNotificationAccess()
              }
            }
          }
          if (link === session) finishLink()
        } catch (_: CancellationException) {
          if (link === session) finishLink("Passenger session expired.")
        } catch (_: SecurityException) {
          if (link === session) finishLink("Sharing stopped. Check Nearby devices and notification permissions on this phone.")
        } catch (_: Exception) {
          if (link === session) finishLink(
            if (state.value == LinkState.Sharing) "Passenger disconnected. Sharing has stopped."
            else "No connection. Keep both devices nearby and start sharing again.",
          )
        }
      }
    } catch (_: RuntimeException) {
      finishLink("Couldn’t start sharing. Check Bluetooth, notifications and pairing.")
    }
    return START_NOT_STICKY
  }

  private fun showStatus(message: String) {
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, "Passenger display", NotificationManager.IMPORTANCE_LOW).apply {
        setShowBadge(false)
      },
    )
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val open = PendingIntent.getActivity(this, 170, Intent(this, PassengerActivity::class.java), flags)
    val end = PendingIntent.getService(this, 171, Intent(this, javaClass).setAction(STOP), flags)
    val notification = NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_launcher_foreground)
      .setContentTitle("Icy Lyrics · Passenger display")
      .setContentText(message)
      .setContentIntent(open)
      .setOngoing(true)
      .setSilent(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop sharing", end)
      .build()
    ServiceCompat.startForeground(this, 172, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
  }

  private fun finishLink(message: String? = null) {
    sharedSample.value = null
    sample = null
    val previous = link
    link = null
    previous?.close()
    state.value = if (message == null) LinkState.Idle else LinkState.Ended(message)
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    sharedSample.value = null
    sample = null
    val previous = link
    link = null
    previous?.close()
    scope.cancel()
    if (state.value !is LinkState.Ended) state.value = LinkState.Idle
    super.onDestroy()
  }

  internal companion object {
    private const val SHARE = "com.icy.lyrics.github.SHARE_WITH_PASSENGER"
    private const val STOP = "com.icy.lyrics.github.STOP_SHARING"
    private const val ADDRESS = "device"
    private const val DEMO = "demo"
    private const val CONTROL = "transport"
    private const val CHANNEL = "passenger"
    private val state = MutableStateFlow<LinkState>(LinkState.Idle)
    val status = state.asStateFlow()
    // The projected sample must use the same clock as the connected guest.
    // Only the interactive sample is shared, never an extra media session.
    private val sharedSample = MutableStateFlow<CarSample?>(null)
    val currentSample = sharedSample.asStateFlow()

    fun canShowStop(context: Context): Boolean {
      val manager = context.getSystemService(NotificationManager::class.java)
      return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
        manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun start(context: Context, device: String, demo: Boolean, controls: Boolean) {
      state.value = LinkState.Connecting
      try {
        ContextCompat.startForegroundService(context, Intent(context, PassengerShareService::class.java)
          .setAction(SHARE).putExtra(ADDRESS, device).putExtra(DEMO, demo).putExtra(CONTROL, controls))
      } catch (_: RuntimeException) {
        state.value = LinkState.Ended("Couldn’t start sharing. Open Icy Lyrics and try again.")
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, PassengerShareService::class.java))
      state.value = LinkState.Idle
    }
  }
}
