package drive.dementre

import android.app.PendingIntent
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun accessoryVersion(bytes: ByteArray, count: Int): Int? {
    if (count != 2 || bytes.size < 2) return null
    return ((bytes[0].toInt() and 255) or ((bytes[1].toInt() and 255) shl 8)).takeIf { it > 0 }
}

@Composable
internal fun UsbPanel(manager: UsbManager, device: UsbDevice) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(manager.hasPermission(device)) }
    var canStart by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf(false) }
    var probe by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(device.deviceId) {
        while (true) {
            granted = manager.hasPermission(device)
            delay(500)
        }
    }
    LaunchedEffect(granted, probe) {
        if (!granted || probe == 0) return@LaunchedEffect
        busy = true
        try {
            var detected = false
            status = withContext(Dispatchers.IO) {
                val connection = manager.openDevice(device) ?: return@withContext "Не удалось открыть устройство"
                try {
                    if (isAccessory(device.vendorId, device.productId)) {
                        val (major, minor) = usbVersion(device, connection)
                        return@withContext "Сервер ответил по USB: версия " + major + "." + minor
                    }
                    val bytes = ByteArray(2)
                    // Android Open Accessory GET_PROTOCOL, vendor request, device-to-host.
                    val count = connection.controlTransfer(0xc0, 51, 0, 0, bytes, 2, 1000)
                    val version = accessoryVersion(bytes, count)
                    detected = version != null
                    when {
                        version == null -> "Устройство не сообщило версию AOA"
                        start -> {
                            val sent = startAccessory { request, index, data ->
                                connection.controlTransfer(0x40, request, 0, index, data, data.size, 1000)
                            }
                            if (sent) "Запуск AOA запрошен. Ожидание повторного обнаружения"
                            else "Устройство не приняло запрос запуска AOA"
                        }
                        else -> "Версия протокола AOA: " + version
                    }
                } finally {
                    connection.close()
                }
            }
            canStart = detected
        } catch (e: java.io.IOException) {
            status = e.message ?: "Ошибка обмена по USB"
        } catch (_: SecurityException) {
            status = "Нет доступа к USB-устройству"
        } finally {
            busy = false
        }
    }
    Text("USB " + device.vendorId.toString(16) + ":" + device.productId.toString(16) + " · №" + device.deviceId)
    if (isAccessory(device.vendorId, device.productId)) {
        Text("Телефон обнаружен в режиме USB-аксессуара")
    }
    OutlinedButton(enabled = !busy, onClick = {
        if (manager.hasPermission(device)) {
            start = false
            probe++
        } else {
            val result = PendingIntent.getBroadcast(context, device.deviceId,
                Intent(context.packageName + ".USB_PERMISSION").setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            try {
                manager.requestPermission(device, result)
            } catch (_: SecurityException) {
                status = "Запрос доступа недоступен"
            }
        }
    }) {
        Text(if (busy) "Проверка…" else if (granted && isAccessory(device.vendorId, device.productId)) "Запросить версию Android Auto" else if (granted) "Проверить протокол AOA" else "Разрешить доступ к USB")
    }
    if (granted && canStart && !isAccessory(device.vendorId, device.productId)) {
        OutlinedButton(enabled = !busy, onClick = {
            start = true
            probe++
        }) { Text("Переключить телефон в режим аксессуара") }
    }
    if (status.isNotEmpty()) Text(status)
}
