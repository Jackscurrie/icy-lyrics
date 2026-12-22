package com.icy.lyrics.core.platform.timing

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo

/** A snapshot of an output port. Its numeric port ID only lasts until disconnect. */
internal data class MediaOutput(val type: Int, val address: String?, val productName: String?) {
  // Only compare numeric port types. Older systems never report the newer BLE values.
  @get:SuppressLint("InlinedApi")
  val bluetooth: Boolean get() = type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
    type == AudioDeviceInfo.TYPE_HEARING_AID || type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
    type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_BLE_BROADCAST
}

internal data class PairedOutput(val address: String, val alias: String?, val name: String?) {
  fun matches(label: String): Boolean = label.equals(alias?.trim(), true) || label.equals(name?.trim(), true)
}

private val addressPattern = Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")
private val maskedAddressPattern = Regex("(?i)XX:XX:XX:XX:[0-9a-f]{2}:[0-9a-f]{2}")
private val hiddenAddresses = setOf("02:00:00:00:00:00", "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")

private fun String?.hardwareAddress(): String? =
  this?.trim()?.uppercase()?.takeIf { addressPattern.matches(it) && it !in hiddenAddresses }

// On a first Bluetooth grant Android can keep returning a masked audio port
// until the next process start. Compare only with the permission-granted paired
// list. A suffix alone is never a storage key or evidence of an active route.
private fun MediaOutput.pairedAddress(paired: List<PairedOutput>): String? {
  val port = address?.trim() ?: return null
  port.hardwareAddress()?.let { return it }
  if (!maskedAddressPattern.matches(port)) return null
  val suffix = port.takeLast(6)
  return paired.singleOrNull { it.address.endsWith(suffix, ignoreCase = true) }?.address.hardwareAddress()
}

private fun String?.deviceLabel(): String? = this?.trim()?.takeIf {
  it.isNotEmpty() && !it.equals("Phone", true) && !it.equals("This phone", true) &&
    !it.equals("Bluetooth", true) && !it.equals("Bluetooth device", true) &&
    !addressPattern.containsMatchIn(it) && !it.startsWith("XX:XX:", true)
}

/**
 * An explicit music route wins even if another Bluetooth device remains connected.
 * On older Android versions only trust a matching selected output, never just the
 * first Bluetooth port. No route, port ID or hardware address is stored as a label.
 */
internal fun resolveBluetoothOutput(
  music: List<MediaOutput>,
  available: List<MediaOutput>,
  selectedName: String?,
  selectedBluetooth: Boolean?,
  paired: List<PairedOutput>,
  playingAddress: String? = null,
  soleConnectedA2dpAddress: String? = null,
): BluetoothRoute? {
  val selectedLabel = selectedName.deviceLabel()
  val playing = playingAddress.hardwareAddress()
  val output = if (music.isNotEmpty()) {
    val outputs = music.filter { it.bluetooth }
    outputs.singleOrNull() ?: outputs.singleOrNull { playing != null && it.pairedAddress(paired) == playing }
  } else {
    val outputs = available.filter { it.bluetooth }
    val a2dp = outputs.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    val playingPort = playing?.let { address ->
      a2dp.singleOrNull { it.pairedAddress(paired) == address }
        ?: a2dp.singleOrNull()?.takeIf { it.pairedAddress(paired) == null }
    }
    when {
      playingPort != null -> playingPort
      selectedBluetooth == false -> null
      selectedBluetooth == true && outputs.size == 1 -> outputs.single()
      selectedLabel != null -> outputs.singleOrNull { selectedLabel.equals(it.productName?.trim(), true) }
      else -> null
    }
  } ?: return null

  val product = output.productName.deviceLabel()
  val isA2dp = output.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
  val explicit = output.pairedAddress(paired) ?: playing.takeIf { isA2dp }
  val label = product ?: selectedLabel.takeIf { selectedBluetooth == true }
  val candidates = if (explicit == null && label != null) paired.filter { it.matches(label) } else emptyList()
  // Paused A2DP devices aren't "playing". Only use a sole connected profile
  // after music routing has confirmed A2DP, never as evidence of a route itself.
  val soleConnected = soleConnectedA2dpAddress.hardwareAddress()?.takeIf { address ->
    isA2dp && (music.isNotEmpty() || selectedBluetooth == true) &&
      (candidates.isEmpty() || candidates.any { it.address.equals(address, true) })
  }
  val address = explicit ?: candidates.singleOrNull()?.address.hardwareAddress() ?: soleConnected
  val device = address?.let { key -> paired.firstOrNull { it.address.equals(key, ignoreCase = true) } }
  val name = device?.alias.deviceLabel() ?: device?.name.deviceLabel() ?: label
  if (address == null) {
    // A masked address or ambiguous name cannot safely identify two different headsets.
    if (name == null || candidates.size > 1 || available.count {
        it.bluetooth && it.productName?.trim().equals(name, true)
      } > 1) return null
  }
  val key = BluetoothDeviceKeyFactory.create(address, output.type, name.orEmpty())
  val display = when {
    name == null -> "Bluetooth device · ${key.takeLast(4).uppercase()}"
    paired.count { it.matches(name) } > 1 -> "$name · ${key.takeLast(4).uppercase()}"
    else -> name
  }
  return BluetoothRoute(
    deviceKey = key,
    displayName = display,
    routeType = output.type,
    identityKind = if (address != null) BluetoothIdentityKind.ADDRESS_HASH else BluetoothIdentityKind.FALLBACK_TYPE_AND_NAME,
  )
}
