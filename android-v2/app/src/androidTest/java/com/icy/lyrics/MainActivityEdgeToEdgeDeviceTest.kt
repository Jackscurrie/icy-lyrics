package com.icy.lyrics

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks real Window/decor geometry, including Android 13 where edge-to-edge is not enforced. */
@RunWith(AndroidJUnit4::class)
class MainActivityEdgeToEdgeDeviceTest {
  @Test fun contentStaysEdgeToEdgeInPortraitAndAfterRotation() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
      scenario.onActivity { originalOrientation = it.requestedOrientation }
      try {
        listOf(
          ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
          ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE,
          ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
        ).forEach { (requested, expected) ->
          scenario.onActivity { it.requestedOrientation = requested }
          val deadline = System.nanoTime() + 8_000_000_000L
          var laidOut = false
          while (!laidOut && System.nanoTime() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
              val content = activity.findViewById<View>(android.R.id.content)
              val bounds = activity.windowManager.currentWindowMetrics.bounds
              laidOut = activity.resources.configuration.orientation == expected &&
                content.width == bounds.width() && content.height == bounds.height()
            }
            if (!laidOut) Thread.sleep(50)
          }
          assertTrue("Content must cover the full window in orientation $expected; screens handle safe insets", laidOut)
          scenario.onActivity { activity ->
            val content = activity.findViewById<View>(android.R.id.content)
            val location = IntArray(2).also(content::getLocationInWindow)
            assertEquals("No decor-level left inset", 0, location[0])
            assertEquals("No decor-level top inset", 0, location[1])
          }
        }
      } finally {
        scenario.onActivity { it.requestedOrientation = originalOrientation }
      }
    }
  }
}
