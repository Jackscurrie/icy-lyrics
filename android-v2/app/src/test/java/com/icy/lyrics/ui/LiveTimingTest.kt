package com.icy.lyrics.ui

import com.icy.lyrics.core.lyrics.timing.PlaybackClock
import com.icy.lyrics.core.lyrics.timing.PlaybackSample
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTimingTest {
  private val route = BluetoothRoute("buds", "Studio", 8, BluetoothIdentityKind.ADDRESS_HASH)

  @Test fun rapidTapsKeepEveryStepAndResetOnlyTheDevice() {
    val adjustment = LiveTimingAdjustment(route, -110, null)
    val saved = mutableListOf<Int?>()
    repeat(4) { adjustment.step(true) { saved += it } }
    adjustment.step(false) { saved += it }
    assertTrue(adjustment.hasOverride)
    adjustment.reset { saved += it }
    assertFalse(adjustment.hasOverride)
    assertEquals(-110, adjustment.value)
    assertEquals(listOf(-100, -90, -80, -70, -80, null), saved)
  }

  @Test fun globalSliderPreviewsBeforeSavingAndClampsAtBothEnds() {
    val adjustment = LiveTimingAdjustment(null, 10, null)
    val saved = mutableListOf<Int?>()
    adjustment.preview(-8_000f)
    assertEquals(-5_000, adjustment.value)
    adjustment.preview(9_000f)
    assertEquals(5_000, adjustment.value)
    adjustment.preview(-125.7f)
    assertEquals(-130, adjustment.value)
    assertTrue(saved.isEmpty())
    adjustment.save { saved += it }
    adjustment.reset { saved += it }
    assertEquals(listOf(-130, 0), saved)
    assertEquals(0, adjustment.value)
  }

  @Test fun previewMovesOnlyTheLyricsClockAndByExactlyOneStep() {
    val clock = PlaybackClock()
    clock.update(PlaybackSample("sample", 3_500, 500, true))
    val adjustment = LiveTimingAdjustment(route, -10, 70)
    val initial = clock.frameAt(1_000, adjustment.value)!!
    adjustment.step(true) {}
    val later = clock.frameAt(1_000, adjustment.value)!!
    assertEquals(initial.rawPositionMs, later.rawPositionMs)
    assertEquals(initial.lyricsPositionMs - 10L, later.lyricsPositionMs)
    adjustment.step(false) {}
    assertEquals(initial, clock.frameAt(1_000, adjustment.value))
  }

  @Test fun disablingBluetoothMemoryImmediatelyRestoresTheGlobalClock() {
    val settings = AppSettings(globalTimingOffsetMs = 340, activeBluetoothDevice = route,
      activeBluetoothTimingOffsetMs = -210)
    assertEquals(-210, settings.effectiveTimingOffsetMs)
    assertEquals(340, settings.copy(rememberBluetoothOffsets = false).effectiveTimingOffsetMs)
  }
}
