package drive.dementre.headset

import android.bluetooth.BluetoothManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Build

internal enum class Profile(val title: String) {
    Stereo("A2DP"), HandsFree("SCO"), LowEnergy("LE Audio")
}

internal fun bluetoothProfile(type: Int): Profile? = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> Profile.Stereo
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> Profile.HandsFree
    AudioDeviceInfo.TYPE_BLE_HEADSET -> if (Build.VERSION.SDK_INT >= 31) Profile.LowEnergy else null
    else -> null
}

private val macPattern = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")
internal fun stableAddress(value: String?): String? = value?.uppercase()?.takeIf {
    macPattern.matches(it) && it != "00:00:00:00:00:00" && it != "02:00:00:00:00:00"
}

internal data class HeadsetPort(val id: Int, val label: String, val profile: Profile, val address: String?) {
    // When Android hides the address, the selection is valid only for this attached port.
    val key: String get() = address?.let { "${profile.name}/$it" } ?: "port/$id"
}

internal fun selectedPort(ports: List<HeadsetPort>, key: String?): HeadsetPort? =
    if (key == null) ports.singleOrNull() else ports.singleOrNull { it.key == key }

internal fun AudioDeviceInfo.headsetAddress() =
    if (Build.VERSION.SDK_INT >= 28) stableAddress(address) else null

internal fun AudioDeviceInfo.matches(port: HeadsetPort): Boolean =
    id == port.id && bluetoothProfile(type) == port.profile &&
        (port.address == null || headsetAddress() == port.address)

internal fun AudioDeviceInfo.describeHeadset(context: Context, canReadNames: Boolean): HeadsetPort? {
    val profile = bluetoothProfile(type) ?: return null
    val address = headsetAddress()
    val name = if (address != null && canReadNames) {
        try {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)?.name
        } catch (_: SecurityException) { null }
    } else null
    val label = name?.takeIf { it.isNotBlank() } ?: productName.toString().takeIf {
        it.isNotBlank() && it != Build.MODEL
    } ?: "Bluetooth-гарнитура"
    return HeadsetPort(id, label, profile, address)
}
