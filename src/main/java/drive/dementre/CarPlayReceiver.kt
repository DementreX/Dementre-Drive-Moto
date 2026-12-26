package drive.dementre

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice

/** Only the installed receiver knows how it is provisioned. No credentials enter Compose state. */
internal sealed interface CarPlaySetup {
    data object Checking : CarPlaySetup
    data object Ready : CarPlaySetup
    data class Blocked(val title: String, val explanation: String) : CarPlaySetup
}

internal data class CarPlaySession(
    val title: String,
    val wireless: Boolean = false,
    val listening: Boolean = false,
    val live: Boolean = false
) {
    fun status(setup: CarPlaySetup): String = when {
        live || listening -> title
        setup is CarPlaySetup.Blocked -> setup.title
        setup == CarPlaySetup.Checking -> "Проверка настроек CarPlay…"
        else -> title
    }
}

/** App-local integration point. Implementations own discovery, authorization and projection. */
internal interface CarPlayReceiver {
    val receiverAddress: ReceiverAddress? get() = null
    suspend fun checkSetup(context: Context): CarPlaySetup
    fun session(devices: List<UsbDevice>): CarPlaySession
    fun permissions(wireless: Boolean): List<String>
    fun settings(context: Context): Intent
    fun connect(context: Context, wireless: Boolean): String
    fun show(context: Context)
    fun discoveryRequest(): Intent?
    fun stop(context: Context)
}
