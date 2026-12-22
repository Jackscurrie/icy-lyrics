package com.icy.lyrics.androidauto

import android.content.Context
import android.content.Intent
import android.view.Display
import androidx.core.content.edit
import com.icy.lyrics.ui.LandscapeMode
import com.icy.lyrics.ui.MixedMediaSide

internal data class CarLayout(
  val mode: LandscapeMode = LandscapeMode.MIXED,
  val side: MixedMediaSide? = null,
  val background: Boolean? = null,
)

/** The host removes the display (and its saved state) on disconnect. Remember
 * only the user's layout, never the receiver, session, current track or clock. */
internal class CarDisplayPreferences(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences("car_layout", Context.MODE_PRIVATE)

  fun read() = CarLayout(
    mode = LandscapeMode.entries.find { it.name == prefs.getString("view", null) } ?: LandscapeMode.MIXED,
    side = MixedMediaSide.entries.find { it.name == prefs.getString("side", null) },
    background = prefs.getBoolean("background", true).takeIf { prefs.contains("background") },
  )

  fun write(layout: CarLayout) = prefs.edit {
    putString("view", layout.mode.name)
    putString("side", layout.side?.name)
    if (layout.background == null) remove("background") else putBoolean("background", layout.background)
  }

  companion object {
    fun projected(intent: Intent, displayId: Int) =
      displayId > Display.DEFAULT_DISPLAY && intent.action == Intent.ACTION_MAIN &&
        intent.hasCategory("android.intent.category.CAR_LAUNCHER")
  }
}
