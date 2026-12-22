package com.icy.lyrics.androidauto

import com.icy.lyrics.core.platform.timing.BluetoothDeviceKeyFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CarBluetoothTest {
  private val address = "10:20:30:40:50:60"
  private val receiver = assertNotNull(pairedCarDevice(address, " Pioneer ", "Stereo"))
  private val other = assertNotNull(pairedCarDevice("10:20:30:40:50:61", null, "Other car"))

  @Test
  fun linkMatchesPhoneTimingKeyEvenAfterRenameOrRouteTypeChange() {
    assertEquals("Pioneer", receiver.label)
    val renamed = assertNotNull(pairedCarDevice(address, "New name", "Stereo"))
    assertEquals(receiver.key, renamed.key)
    assertEquals(BluetoothDeviceKeyFactory.create(address, 8, "Stereo"), receiver.key)
    assertFalse(address in receiver.toString())
  }

  @Test
  fun bothProfilesContributeAndOnlyPairedDevicesAreOffered() {
    val paired = listOf(receiver, other)
    val hfp = listOf(receiver.key)
    val a2dp = listOf(other.key, "unpaired")
    val devices = carBluetoothChoices(paired, listOf(hfp, a2dp))
    assertEquals(setOf(receiver.key, other.key), devices.map { it.key }.toSet())
    assertTrue(devices.all { it.connected })

    val callsOnly = carBluetoothChoices(paired, listOf(hfp, emptyList()))
    assertEquals(listOf(receiver.copy(connected = true), other), callsOnly)
    val musicOnly = carBluetoothChoices(paired, listOf(emptyList(), a2dp))
    assertEquals(listOf(other.copy(connected = true), receiver), musicOnly)
    assertEquals(1, carBluetoothChoices(paired, listOf(hfp, hfp)).count { it.connected })
    assertTrue(carBluetoothChoices(paired, emptyList()).none { it.connected })
  }

  @Test
  fun sameNamedDevicesHaveDistinctShortLabelsEvenIfSuffixesInitiallyMatch() {
    val twins = listOf(
      CarBluetoothDevice("bt:address:000000000011abcd", "Stereo", false),
      CarBluetoothDevice("bt:address:000000000022abcd", "stereo", false),
    )
    val labels = carBluetoothChoices(twins, emptyList()).map { it.label }
    assertEquals(listOf("Stereo · 11ABCD", "stereo · 22ABCD"), labels)
    assertEquals(labels, carBluetoothChoices(twins.reversed(), emptyList()).map { it.label })
    val different = other.copy(label = receiver.label, key = "bt:address:0000000000000000")
    val choices = carBluetoothChoices(listOf(receiver, different), emptyList())
    assertNotEquals(choices.first().label, choices.last().label)
  }

  @Test
  fun hiddenAddressesAreRejectedAndNamesNeverExposeAnAddress() {
    listOf(null, "", "unknown", "XX:XX:XX:XX:50:60", "00:00:00:00:00:00", "02:00:00:00:00:00",
      "ff:ff:ff:ff:ff:ff", "10:20:30:40:50").forEach { invalid ->
      assertNull(pairedCarDevice(invalid, "Car", null))
    }
    assertEquals("Stereo", pairedCarDevice(address, "Stereo $address", "Stereo")?.label)
    assertEquals("Stereo", pairedCarDevice(address, "Phone", "Stereo")?.label)
    assertEquals("Stereo", pairedCarDevice(address, "BT_102030405060", "Stereo")?.label)
    val unnamed = assertNotNull(pairedCarDevice(address, "XX:XX:XX:XX:50:60", "10-20-30-40-50-60"))
    val label = carBluetoothChoices(listOf(unnamed), emptyList()).single().label
    assertEquals("Bluetooth device · ${receiver.key.takeLast(4).uppercase()}", label)
  }
}
