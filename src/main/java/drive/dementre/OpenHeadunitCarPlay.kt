package drive.dementre

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.os.Build
import android.util.Base64
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbPolicy
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object OpenHeadunitCarPlay : CarPlayReceiver {
    override val receiverAddress = OpenHeadunitAddress

    val missingIdentity = CarPlaySetup.Blocked(
        "Для CarPlay нужна Apple MFi Identity",
        "Приёмник не запущен. Без данных MFi iPhone не увидит этот Android в CarPlay по Wi-Fi или USB. " +
            "Сертификат и ключ MFi нужны производителю приёмника. В настройках iPhone их нет."
    )
    val unusableIdentity = CarPlaySetup.Blocked(
        "Не удалось проверить MFi Identity",
        "Приёмник не запущен. Проверьте файлы сертификата и ключа MFi и повторите импорт."
    )

    override suspend fun checkSetup(context: Context): CarPlaySetup = withContext(Dispatchers.IO) {
        try {
            when {
                !CarPlayIdentityFile.present(context) -> missingIdentity
                CarPlayIdentityFile.isValid(context, { Base64.decode(it, Base64.DEFAULT) }) -> CarPlaySetup.Ready
                else -> unusableIdentity
            }
        } catch (_: Exception) {
            unusableIdentity
        }
    }

    override fun session(devices: List<UsbDevice>): CarPlaySession {
        val service = AapService.instance
        val wired = service?.carPlayNativeManagerIfMade
        val radio = service?.carPlayWirelessManagerIfMade
        val useRadio = radio?.isLive == true || (wired?.isLive != true && radio?.isListening == true)
        val phase = (if (useRadio) radio?.phase?.value else wired?.phase?.value) ?: Phase.Idle
        return describe(
            phase, wireless = useRadio, listening = radio?.isListening == true,
            live = wired?.isLive == true || radio?.isLive == true,
            plugged = devices.any { IphoneUsbPolicy.isIphone(it.vendorId, it.productId, it.productName) }
        )
    }

    internal fun describe(
        phase: Phase, wireless: Boolean = false, listening: Boolean = false,
        live: Boolean = false, plugged: Boolean = false
    ): CarPlaySession {
        val title = when (phase) {
            Phase.Idle -> when {
                listening -> "Приём по Wi-Fi включён"
                plugged -> "Устройство Apple подключено по USB"
                else -> "CarPlay готов к запуску"
            }
            Phase.AwaitReenumeration, Phase.AwaitSecondPermission -> "Разрешите iPhone повторный доступ к USB"
            Phase.Opening, Phase.Pairing -> "Подтвердите доверие на iPhone"
            Phase.Iap2, Phase.Authenticating -> "Проверка подключения CarPlay"
            Phase.StartSent, Phase.NetworkUp, Phase.AirPlay -> "Ожидание первого кадра"
            Phase.Streaming -> if (wireless) "CarPlay по Wi-Fi" else "CarPlay по USB"
            is Phase.Ended -> "Сеанс завершён · ${phase.reason}"
        }
        return CarPlaySession(title, wireless, listening, live)
    }

    override fun permissions(wireless: Boolean) =
        if (wireless) wirelessPermissions(Build.VERSION.SDK_INT) else emptyList()

    override fun settings(context: Context) = receiverSettings(context, carPlay = true)

    override fun show(context: Context) {
        context.startActivity(CarPlayNativeActivity.intent(context))
    }

    override fun discoveryRequest(): Intent? {
        val current = session(emptyList())
        if (!current.listening || current.live) return null
        return Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
    }

    override fun stop(context: Context) = sendReceiverCommand(context, AapService.ACTION_STOP_SERVICE)

    override fun connect(context: Context, wireless: Boolean): String {
        val component = App.provide(context)
        if (component.commManager.isBusy) return "Сначала отключите Android Auto"
        val active = session(emptyList())
        if (active.live) {
            show(context)
            return ""
        }
        if (!CarPlayIdentityFile.present(context)) return missingIdentity.title
        if (permissions(wireless).any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })
            return "Разрешите беспроводное подключение в настройках Android"
        if (active.listening && !wireless) return "Сначала остановите беспроводной приём"
        component.settings.apply {
            projectionPlatform = Settings.ProjectionPlatform.CARPLAY
            connectionModes = setOf(if (wireless) Settings.ConnectionMode.WIFI else Settings.ConnectionMode.USB)
            carPlayNativeEnabled = true
            autoStartOnUsb = !wireless
            if (!wireless) {
                listenForUsbDevices = true
                usbConnectOnPlugIn = true
            }
            applyHeadsetSettings(this)
        }
        sendReceiverCommand(context, if (wireless) AapService.ACTION_DRIVE_CARPLAY_WIFI else AapService.ACTION_CHECK_USB)
        return if (wireless) "Запуск беспроводного приёмника…" else "Ищем iPhone. Разрешите доступ к USB и подтвердите доверие на iPhone."
    }
}
