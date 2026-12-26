package drive.dementre

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.wifi.MacAddressPolicy
import com.andrerinas.openheadunit.utils.BluetoothAddressSeedPolicy
import com.andrerinas.openheadunit.utils.BluetoothHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class RadioStatus { ABSENT, PERMISSION, OFF, ON, UNAVAILABLE }

internal fun receiverMac(raw: String?): String? =
    MacAddressPolicy.parse(raw, allowBare = true)?.takeUnless {
        it == "FF:FF:FF:FF:FF:FF" || BluetoothAddressSeedPolicy.isLegacyDefault(it)
    }

internal data class ReceiverBluetooth(
    val radio: RadioStatus,
    val address: String?,
    val detected: Boolean = false
)

/** A configured address wins, including a manual correction made while detection was running. */
internal fun resolveReceiverBluetooth(
    radio: RadioStatus, stored: String?, local: String?
): ReceiverBluetooth {
    val configured = receiverMac(stored)
    val detected = if (radio == RadioStatus.ON) receiverMac(local) else null
    val selected = configured ?: detected
    return ReceiverBluetooth(radio, selected, detected != null && selected == detected)
}

internal interface ReceiverAddress {
    suspend fun refresh(context: Context): ReceiverBluetooth
    fun save(context: Context, address: String)
}

internal object OpenHeadunitAddress : ReceiverAddress {
    @SuppressLint("MissingPermission")
    override suspend fun refresh(context: Context): ReceiverBluetooth {
        val app = context.applicationContext
        val (radio, detected) = withContext(Dispatchers.IO) {
            try {
                val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
                when {
                    adapter == null -> RadioStatus.ABSENT to null
                    Build.VERSION.SDK_INT >= 31 && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                        PackageManager.PERMISSION_GRANTED -> RadioStatus.PERMISSION to null
                    !adapter.isEnabled -> RadioStatus.OFF to null
                    // This is the local adapter, never a headset, bonded phone or Wi-Fi interface.
                    else -> RadioStatus.ON to BluetoothHelper.getBluetoothMacAddress(app, adapter)
                }
            } catch (_: SecurityException) {
                RadioStatus.UNAVAILABLE to null
            } catch (_: IllegalStateException) {
                RadioStatus.UNAVAILABLE to null
            }
        }
        val settings = App.provide(app).settings
        val previous = settings.bluetoothAddress
        val result = resolveReceiverBluetooth(radio, previous, detected)
        if (result.address != null && result.address != previous) settings.bluetoothAddress = result.address
        return result
    }

    override fun save(context: Context, address: String) {
        App.provide(context).settings.bluetoothAddress = if (address.isBlank()) "" else requireNotNull(receiverMac(address))
    }
}
