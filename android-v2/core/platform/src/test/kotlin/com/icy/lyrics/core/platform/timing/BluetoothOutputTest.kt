package com.icy.lyrics.core.platform.timing

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothOutputTest {
  private val buds = MediaOutput(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "AA:BB:CC:DD:10:FF", "Studio")
  private val car = buds.copy(address = "AA:BB:CC:DD:11:FF", productName = "Car")
  private val speaker = MediaOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "", "Phone")
  private val both = listOf(buds, car)
  private val contacts = both.map { PairedOutput(it.address!!, it.productName + " alias", it.productName) }

  @Test fun genericPhoneAndStaleRouterDoNotChooseOrNameTheMusicDevice() {
    val first = resolveBluetoothOutput(listOf(buds), both, "Phone", false, contacts)!!
    val second = resolveBluetoothOutput(listOf(car), both, "Studio", true, contacts)!!
    assertEquals("Studio alias", first.displayName)
    assertEquals("Car alias", second.displayName)
    assertNotEquals(first.deviceKey, second.deviceKey)
    assertEquals(BluetoothDeviceKeyFactory.create(buds.address, 8, "Phone"), first.deviceKey)
    assertEquals(BluetoothDeviceKeyFactory.create(car.address, 8, "Studio"), second.deviceKey)
  }

  @Test fun localOrWiredMusicNeverUsesAConnectedBluetoothPort() {
    listOf(speaker, speaker.copy(type = AudioDeviceInfo.TYPE_WIRED_HEADPHONES),
      speaker.copy(type = AudioDeviceInfo.TYPE_USB_HEADSET)).forEach {
      assertNull(resolveBluetoothOutput(listOf(it), listOf(buds), "Studio", true, contacts, buds.address))
    }
    assertNull(resolveBluetoothOutput(emptyList(), listOf(buds), "Phone", false, contacts))
    assertNull(resolveBluetoothOutput(emptyList(), listOf(buds), "Phone", null, contacts))
  }

  @Test fun sameNamedDevicesAreSeparateAndRenamesKeepTheKey() {
    val twins = contacts.map { it.copy(alias = "Headphones") }
    val profiles = both.map { resolveBluetoothOutput(listOf(it), both, "Phone", null, twins)!! }
    assertNotEquals(profiles[0].deviceKey, profiles[1].deviceKey)
    assertNotEquals(profiles[0].displayName, profiles[1].displayName)
    val renamed = resolveBluetoothOutput(listOf(buds), both, "Phone", null, contacts)!!
    assertEquals(profiles[0].deviceKey, renamed.deviceKey)
    assertEquals("Studio alias", renamed.displayName)
    assertTrue(profiles.none { "AA:BB" in it.toString() })
  }

  @Test fun redactedAddressUsesUniquePairedIdentityOrPlayingDevice() {
    listOf(null, "", "02:00:00:00:00:00", "00:00:00:00:00:00", "XX:XX:XX:XX:10:FF").forEach { bad ->
      val port = buds.copy(address = bad)
      val selected = resolveBluetoothOutput(listOf(port), listOf(port), "Phone", null, contacts)!!
      assertEquals(BluetoothIdentityKind.ADDRESS_HASH, selected.identityKind)
      assertEquals("Studio alias", selected.displayName)
      assertEquals(selected.deviceKey, resolveBluetoothOutput(
        listOf(port.copy(productName = "Phone")), listOf(port), "Phone", null, contacts, buds.address,
      )?.deviceKey)
    }
  }

  @Test fun neverStoresACommonProfileForMaskedDuplicatesOrGenericNames() {
    val unnamed = buds.copy(address = null, productName = "Phone")
    assertNull(resolveBluetoothOutput(listOf(unnamed), listOf(unnamed), "Phone", null, emptyList()))
    val duplicate = unnamed.copy(productName = "Buds")
    assertNull(resolveBluetoothOutput(listOf(duplicate), listOf(duplicate), "Phone", null,
      contacts.map { it.copy(alias = "Buds") }))
    assertNull(resolveBluetoothOutput(listOf(duplicate), listOf(duplicate, duplicate), "Buds", true, emptyList()))
    assertNull(resolveBluetoothOutput(both, both, "Phone", null, contacts))
  }

  @Test fun aPausedMaskedHeadsetCanUseTheSoleConnectedProfileOnlyIfMusicIsRoutedToIt() {
    val hidden = buds.copy(address = "02:00:00:00:00:00", productName = "Phone")
    fun resolve(music: List<MediaOutput>, bluetooth: Boolean? = false) = resolveBluetoothOutput(
      music, listOf(hidden), "Phone", bluetooth, contacts, soleConnectedA2dpAddress = buds.address,
    )
    val profile = resolve(listOf(hidden))!!
    assertEquals("Studio alias", profile.displayName)
    assertEquals(BluetoothDeviceKeyFactory.create(buds.address, 8, ""), profile.deviceKey)
    assertEquals(profile, resolve(emptyList(), bluetooth = true))
    assertNull(resolve(emptyList()))
    assertNull(resolve(listOf(speaker)))
    assertNull(resolve(listOf(hidden.copy(type = AudioDeviceInfo.TYPE_BLE_HEADSET))))
    assertEquals("Car alias", resolve(listOf(car.copy(address = null)))?.displayName)
    assertEquals("Car alias", resolve(listOf(car))?.displayName)
  }

  @Test fun aFreshPermissionGrantKeepsPausedIdenticallyNamedHeadsetsSeparate() {
    val twins = contacts.map { it.copy(alias = "Studio", name = "Studio") }
    val masked = buds.copy(address = "XX:XX:XX:XX:10:ff")
    val next = masked.copy(address = "XX:XX:XX:XX:11:FF")
    // API 36 can return no music devices and a masked port after the grant.
    val first = resolveBluetoothOutput(emptyList(), listOf(masked), "Studio", true, twins)
    val second = resolveBluetoothOutput(emptyList(), listOf(next), "Studio", true, twins)
    assertEquals(second, resolveBluetoothOutput(emptyList(), listOf(next), "Phone", true, twins))
    assertEquals(resolveBluetoothOutput(listOf(buds), both, "Phone", false, twins), first)
    assertEquals(resolveBluetoothOutput(listOf(car), both, "Phone", false, twins), second)
    assertNotEquals(first?.deviceKey, second?.deviceKey)
    assertNull(resolveBluetoothOutput(emptyList(), listOf(next), "Phone", false, twins))
    val collision = twins + PairedOutput("FF:EE:DD:CC:11:FF", "Studio", "Studio")
    assertNull(resolveBluetoothOutput(emptyList(), listOf(next), "Studio", true, collision))
    assertEquals(second, resolveBluetoothOutput(listOf(next), listOf(next), "Phone", null, twins, buds.address))
  }

  @Test fun playingDeviceCanIdentifyAMaskedPortWhenTheAudioPolicyReturnsNoRoute() {
    val hidden = buds.copy(address = null, productName = "Phone")
    val route = resolveBluetoothOutput(emptyList(), listOf(hidden), "Phone", false, contacts, car.address)
    assertEquals("Car alias", route?.displayName)
    assertNull(resolveBluetoothOutput(emptyList(), listOf(buds), "Phone", false, contacts, car.address))
    assertNull(resolveBluetoothOutput(emptyList(), listOf(hidden, hidden), "Phone", false, contacts, car.address))
  }

  @Test fun oldDevicesCanMatchAnExplicitOutputAndBleHeadsetsHaveIndependentKeys() {
    assertEquals("Car alias", resolveBluetoothOutput(emptyList(), both, "Car", null, contacts)?.displayName)
    assertEquals("Studio alias", resolveBluetoothOutput(emptyList(), both, null, null, contacts, buds.address)?.displayName)
    val ble = buds.copy(type = AudioDeviceInfo.TYPE_BLE_HEADSET)
    assertEquals(BluetoothDeviceKeyFactory.create(buds.address, 8, "Old name"),
      resolveBluetoothOutput(listOf(ble), both, "Phone", null, contacts)?.deviceKey)
    val fallback = ble.copy(address = null)
    assertEquals(BluetoothIdentityKind.FALLBACK_TYPE_AND_NAME,
      resolveBluetoothOutput(listOf(fallback), listOf(fallback), "Phone", null, emptyList())?.identityKind)
  }
}
