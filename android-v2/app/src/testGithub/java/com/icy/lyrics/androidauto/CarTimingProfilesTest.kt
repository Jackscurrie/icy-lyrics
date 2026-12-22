package com.icy.lyrics.androidauto

import com.icy.lyrics.core.platform.timing.BluetoothDeviceKeyFactory
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class CarTimingProfilesTest {
  private val firstLink = BluetoothDeviceKeyFactory.create("10:20:30:40:50:61", 8, "Stereo")
  private val secondLink = BluetoothDeviceKeyFactory.create("10:20:30:40:50:62", 8, "Stereo")
  private val pioneer = CarProfile("one", "Pioneer", firstLink, 230)
  private val ford = CarProfile("two", "Mach-E", secondLink, -80)
  private val cars = CarSelection(profiles = listOf(pioneer, ford))

  @Test fun ordinaryBluetoothNeverActivatesACarProfile() {
    val paired = cars.copy(connected = setOf(firstLink))
    assertNull(paired.active)
    assertNull(paired.select(ford.id).manualId)
    val projected = paired.projection(true)
    assertEquals(pioneer, projected.active)
    assertEquals("car:one", pioneer.route.deviceKey)
    assertEquals(BluetoothIdentityKind.NAMED_PROFILE, pioneer.route.identityKind)
    assertNotEquals(firstLink, pioneer.route.deviceKey)
    assertNotEquals(pioneer.route.deviceKey, ford.route.deviceKey)
    assertNull(projected.projection(false).active)
  }

  @Test fun automaticSelectionTracksOnlyAnUnambiguousLinkedCar() {
    val projected = cars.projection(true)
    assertNull(projected.active)
    assertNull(projected.copy(connected = setOf("unknown")).active)
    val first = projected.copy(connected = setOf(firstLink, "headphones"))
    assertEquals(pioneer, first.active)
    val both = first.copy(connected = setOf(secondLink, firstLink))
    assertNull(both.active)
    val second = both.copy(connected = setOf(secondLink))
    assertEquals(ford, second.active)
    assertNull(second.copy(connected = emptySet()).active)
  }

  @Test fun manualChoiceWinsForOneConnectionAndCanReturnToAutomatic() {
    val projected = cars.copy(connected = setOf(firstLink)).projection(true)
    assertNull(projected.select("missing").manualId)
    val chosen = projected.select(ford.id)
    assertEquals(ford, chosen.active)
    assertEquals(ford, chosen.copy(connected = setOf(firstLink, secondLink)).active)
    assertEquals(pioneer, chosen.select(null).active)
    val disconnected = chosen.projection(false)
    assertNull(disconnected.manualId)
    assertNull(disconnected.active)
    assertEquals(pioneer, disconnected.copy(connected = setOf(firstLink)).projection(true).active)
  }

  @Test fun unlinkedProfilesStaySelectableWithoutBluetooth() {
    val rental = CarProfile("rental", "Rental")
    val van = CarProfile("van", "Van")
    val projected = CarSelection().update(rental).update(van).projection(true)
    assertNull(projected.active)
    val selected = projected.select(rental.id).adjust(rental.id, 90)
    assertEquals(rental.copy(offsetMs = 90), selected.active)
    assertEquals(van, selected.select(van.id).active)
    assertNull(selected.projection(false).projection(true).active)
  }

  @Test fun nameAndLinkBelongToOnlyOneProfile() {
    assertFailsWith<IllegalArgumentException> { cars.update(CarProfile("third", "  pIoNeEr  ")) }
    assertFailsWith<IllegalArgumentException> { cars.update(ford.copy(name = "PIONEER")) }
    assertFailsWith<IllegalArgumentException> { cars.update(ford.copy(name = "   ")) }
    assertFailsWith<IllegalArgumentException> { cars.update(ford.copy(link = firstLink)) }
    assertFailsWith<IllegalArgumentException> { cars.update(CarProfile("third", "Rental", secondLink)) }
  }

  @Test fun renamingAndUnlinkingPreserveTheProfileAndFreeTheOldLink() {
    val projected = cars.copy(connected = setOf(firstLink)).projection(true)
    val renamed = projected.update(pioneer.copy(name = "  Daily driver  "))
    val expected = pioneer.copy(name = "Daily driver")
    assertEquals(expected, renamed.active)
    assertEquals(pioneer.route.deviceKey, renamed.active?.route?.deviceKey)
    assertEquals(2, renamed.profiles.size)
    val unlinked = renamed.update(expected.copy(link = null))
    assertNull(unlinked.active)
    assertEquals(expected.copy(link = null), unlinked.select(pioneer.id).active)
    val replacement = CarProfile("third", "Replacement", firstLink)
    assertEquals(replacement, unlinked.update(replacement).active)
  }

  @Test fun adjustmentsClampAndResetOnlyTheTargetCar() {
    val projected = cars.projection(true).select(pioneer.id)
    val high = projected.adjust(pioneer.id, 6_000)
    assertEquals(5_000, high.active?.offsetMs)
    val low = high.adjust(pioneer.id, -6_000)
    assertEquals(-5_000, low.active?.offsetMs)
    val zero = low.adjust(pioneer.id, 0)
    assertEquals(0, zero.active?.offsetMs)
    val reset = zero.adjust(pioneer.id, null)
    assertEquals(pioneer.copy(offsetMs = null), reset.active)
    assertEquals(ford, reset.select(ford.id).active)
  }

  @Test fun delayedAdjustmentCannotAffectTheNextCarOrReviveADeletedProfile() {
    val projected = cars.copy(connected = setOf(secondLink)).projection(true)
    val pending = projected.select(pioneer.id)
    val switched = pending.select(null).adjust(pioneer.id, 320)
    assertEquals(ford, switched.active)
    assertEquals(320, switched.select(pioneer.id).active?.offsetMs)
    val removed = switched.select(pioneer.id).remove(pioneer.id)
    assertNull(removed.manualId)
    assertEquals(ford, removed.active)
    assertEquals(listOf(ford), removed.profiles)
    assertEquals(removed, removed.adjust(pioneer.id, 400))
    assertEquals(removed, removed.adjust(pioneer.id, null))
  }
}
