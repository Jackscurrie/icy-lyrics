package com.icy.lyrics.overlay

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager

/** x/y are relative to WindowManager's stable, inset-safe frame, not the display origin. */
internal fun overlayWindowLayoutParams(size: OverlaySize, position: OverlayPosition) =
  WindowManager.LayoutParams(
    size.width, size.height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
    PixelFormat.TRANSLUCENT,
  ).apply {
    gravity = Gravity.TOP or Gravity.LEFT
    x = position.x
    y = position.y
    // Use the modern cutout mode and explicitly fit the SAME stable safe frame
    // used by availableSize(). A left-side camera cutout must affect the frame's
    // origin as well as its width. Never add its offset a second time to x/y.
    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
    setFitInsetsSides(WindowInsets.Side.all())
    // Avoid jumps/covered controls when the underlying player hides system bars.
    setFitInsetsIgnoringVisibility(true)
    title = "Icy Lyrics floating window"
  }
