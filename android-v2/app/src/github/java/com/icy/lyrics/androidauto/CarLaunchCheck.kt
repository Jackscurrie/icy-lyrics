package com.icy.lyrics.androidauto

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.view.View
import androidx.core.content.edit
import androidx.core.view.doOnAttach
import androidx.core.view.doOnLayout

/**
 * Only the most recent projected launch. These preferences are outside the app's
 * backup allowlist. No account, media, display identifier or launch extras are saved.
 */
internal class CarLaunchCheck(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences("car_launch", Context.MODE_PRIVATE)

  data class Result(
    val startedAt: Long,
    val drewFrame: Boolean,
    val width: Int,
    val height: Int,
    val stoppedAt: Long?,
  )

  private var launch = 0L

  fun last(): Result? {
    val time = prefs.getLong(STARTED, 0L)
    return if (time == 0L) null else Result(
      time, prefs.getLong(DRAWN, 0L) == time, prefs.getInt(WIDTH, 0), prefs.getInt(HEIGHT, 0),
      prefs.getLong(STOPPED, 0L).takeIf { it > 0L },
    )
  }

  fun reset() = prefs.edit { clear() }

  fun stopped() {
    if (launch > 0L && prefs.getLong(STARTED, 0L) == launch) {
      prefs.edit { putLong(STOPPED, System.currentTimeMillis()) }
    }
  }

  fun observe(update: (Result?) -> Unit): () -> Unit {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> update(last()) }
    prefs.registerOnSharedPreferenceChangeListener(listener)
    update(last())
    return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
  }

  fun record(intent: Intent, displayId: Int, view: View) {
    if (!CarDisplayPreferences.projected(intent, displayId)) return
    val time = System.currentTimeMillis()
    launch = time
    prefs.edit { clear(); putLong(STARTED, time) }
    view.doOnAttach { root ->
      if (root.display?.displayId != displayId) return@doOnAttach
      root.doOnLayout {
        if (prefs.getLong(STARTED, 0L) == time) {
          prefs.edit { putInt(WIDTH, it.width); putInt(HEIGHT, it.height) }
        }
      }
      if (!root.isHardwareAccelerated) return@doOnAttach
      // A committed frame was submitted to the display. The head unit can still hide it.
      root.viewTreeObserver.registerFrameCommitCallback {
        if (prefs.getLong(STARTED, 0L) == time) prefs.edit { putLong(DRAWN, time) }
      }
      root.postInvalidateOnAnimation()
    }
  }

  private companion object {
    const val STARTED = "started"
    const val DRAWN = "drawn"
    const val WIDTH = "width"
    const val HEIGHT = "height"
    const val STOPPED = "stopped"
  }
}
