package com.icy.lyrics.overlay

import android.view.WindowInsets
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OverlayWindowLayoutDeviceTest {
  @Test fun overlayFitsAllStableSystemInsetsWithoutLegacyCutoutModes() {
    val params = overlayWindowLayoutParams(OverlaySize(200, 400), OverlayPosition(25, 60))
    assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
      params.layoutInDisplayCutoutMode)
    assertEquals(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(), params.fitInsetsTypes)
    assertEquals(WindowInsets.Side.all(), params.fitInsetsSides)
    assertTrue(params.isFitInsetsIgnoringVisibility)
    assertEquals(25, params.x)
    assertEquals(60, params.y)
    assertEquals(200, params.width)
    assertEquals(400, params.height)
    assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, params.type)
    assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
  }
}
