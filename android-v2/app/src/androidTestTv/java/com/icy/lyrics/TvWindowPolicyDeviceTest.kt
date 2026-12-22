package com.icy.lyrics

import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvWindowPolicyDeviceTest {
  @Test
  fun mergedTvActivityIsUnlockedAndEdgeToEdgeBeforeAndAfterRecreation() {
    ActivityScenario.launch(TvMainActivity::class.java).use { scenario ->
      InstrumentationRegistry.getInstrumentation().waitForIdleSync()
      scenario.onActivity(::assertWindowPolicy)
      scenario.recreate()
      InstrumentationRegistry.getInstrumentation().waitForIdleSync()
      scenario.onActivity(::assertWindowPolicy)
    }
  }

  private fun assertWindowPolicy(activity: TvMainActivity) {
    val info = activity.packageManager.getActivityInfo(activity.componentName, 0)
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, info.screenOrientation)
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
    assertEquals(
      WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
      activity.window.attributes.layoutInDisplayCutoutMode,
    )
  }
}
