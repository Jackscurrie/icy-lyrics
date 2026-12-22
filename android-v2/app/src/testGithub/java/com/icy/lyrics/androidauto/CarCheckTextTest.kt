package com.icy.lyrics.androidauto

import androidx.car.app.connection.CarConnection
import com.icy.lyrics.carCheckText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CarCheckTextTest {
  @Test fun connectedHostWithNoWindowCanStillBeReported() {
    val text = carCheckText("18.2", CarConnection.CONNECTION_TYPE_PROJECTION, null, 1234L, "16")
    assertTrue(text.startsWith("Icy Lyrics GitHub "))
    assertEquals(listOf("Android 16 · Android Auto 18.2", "Projection connected now",
      "No projected launch recorded"), text.lines().drop(1))
  }

  @Test fun previousLaunchAndCurrentConnectionAreSeparate() {
    val time = 1_900_000_000_000L
    val result = CarLaunchCheck.Result(time, true, 800, 480, time + 439)
    val text = carCheckText("18.2", CarConnection.CONNECTION_TYPE_NOT_CONNECTED, result, time + 35_875, "16")
    assertEquals(listOf("Projection disconnected now", "Last projected launch 35s ago",
      "Car window 800 × 480 px", "First frame submitted", "Screen stopped after 439 ms"),
      text.lines().drop(2))
    assertFalse(text.contains(time.toString()))
    assertFalse(text.contains("driving"))
  }

  @Test fun unknownSizeOrClockAndUnconfirmedFrameAreNotReportedAsSuccessful() {
    val last = CarLaunchCheck.Result(2000L, false, 0, 0, null)
    val text = carCheckText(null, -1, last, 1000L, "15")
    assertEquals(listOf("Android 15 · Android Auto not found", "Projection status unknown",
      "Last projected launch time unknown", "No frame confirmed", "No stop recorded"),
      text.lines().drop(1))
    assertTrue(carCheckText(null, -1, last.copy(stoppedAt = 300L), 3000L, "15").endsWith("Screen stopped"))
  }
}
