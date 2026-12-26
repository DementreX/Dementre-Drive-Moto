package drive.dementre

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal enum class ProjectionRoute(val title: String) {
    Usb("USB"), Wireless("Wi-Fi"), CarPlay("CarPlay")
}

@Composable
internal fun ProjectionPanel(visible: Boolean, motorcycle: Boolean) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("projection", Context.MODE_PRIVATE) }
    var route by rememberSaveable { mutableStateOf(ProjectionRoute.Usb) }
    var byAddress by rememberSaveable { mutableStateOf(false) }
    var phone by rememberSaveable { mutableStateOf(prefs.getString("phone", "").orEmpty()) }
    var address by rememberSaveable { mutableStateOf(prefs.getString("address", "").orEmpty()) }
    var install by remember { mutableStateOf(receiverInstall(context)) }
    var session by remember { mutableStateOf(ReceiverSession.Unknown) }
    var notice by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        while (true) {
            install = receiverInstall(context)
            session = if (install == ReceiverInstall.Ready) {
                try { querySession(context) } catch (_: SecurityException) { ReceiverSession.Unknown }
            } else ReceiverSession.Unknown
            delay(5000)
        }
    }

    fun open(intent: Intent?) {
        notice = ""
        if (intent == null) {
            notice = "Не удалось открыть приёмник"
            return
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            notice = "Приложение для этого действия недоступно"
        } catch (_: SecurityException) {
            notice = "Android отклонил запуск"
        }
    }
    val mainButton = Modifier.fillMaxWidth().heightIn(min = if (motorcycle) 76.dp else 52.dp)
    Text("Проекция телефона", style = MaterialTheme.typography.titleLarge)
    if (install != ReceiverInstall.Ready) {
        Text(if (install == ReceiverInstall.Missing)
            "Экран, звук и касания обрабатывает приложение Open Headunit. Установите его на это устройство."
        else "Для управления подключением обновите Open Headunit до версии 4.2.2 или новее.")
        Button(onClick = { open(Intent(Intent.ACTION_VIEW, Uri.parse(RECEIVER_RELEASE))) }, modifier = mainButton) {
            Text("Скачать Open Headunit")
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ProjectionRoute.entries.forEach { option ->
                FilterChip(selected = route == option, onClick = { route = option; notice = "" },
                    label = { Text(option.title) })
            }
        }
        when (route) {
            ProjectionRoute.Usb -> {
                Text("Подключите телефон с Android Auto кабелем передачи данных. Разрешите Open Headunit доступ к USB.")
                Button(onClick = { open(receiverLink("connect")) }, modifier = mainButton) {
                    Text("Подключить Android Auto")
                }
            }
            ProjectionRoute.Wireless -> {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = !byAddress, onClick = { byAddress = false }, label = { Text("По Bluetooth") })
                    FilterChip(selected = byAddress, onClick = { byAddress = true }, label = { Text("По IP") })
                }
                if (byAddress) {
                    Text("Запустите сервер головного устройства в настройках разработчика Android Auto на телефоне. Оба устройства должны быть в одной сети.")
                    OutlinedTextField(value = address, onValueChange = { address = it }, singleLine = true,
                        label = { Text("IPv4 телефона") })
                } else {
                    Text("Выберите Native в настройках беспроводного подключения Open Headunit и выполните первое сопряжение. Введите Bluetooth-имя сопряжённого телефона.")
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, singleLine = true,
                        label = { Text("Имя телефона") })
                }
                Button(onClick = {
                    prefs.edit().putString("address", address.trim()).putString("phone", phone.trim()).apply()
                    open(if (byAddress) receiverLink("connect", "ip", address)
                        else receiverLink("connect", "device_name", phone))
                }, enabled = if (byAddress) validPhoneAddress(address) else phone.isNotBlank(),
                    modifier = mainButton) { Text("Подключить по Wi-Fi") }
            }
            ProjectionRoute.CarPlay -> {
                Text("В Open Headunit откройте Settings → CarPlay, импортируйте собственную MFi Identity и включите Native CarPlay. На iPhone включите Siri. Для беспроводного режима требуется Wi-Fi 5 ГГц.")
            }
        }
        OutlinedButton(onClick = { open(context.packageManager.getLaunchIntentForPackage(RECEIVER_PACKAGE)) }) {
            Text(if (route == ProjectionRoute.CarPlay) "Открыть Open Headunit для CarPlay" else "Открыть Open Headunit")
        }
        if (route != ProjectionRoute.CarPlay) {
            Text(when (session) {
                ReceiverSession.Idle -> "Android Auto: нет активного подключения"
                ReceiverSession.Wired -> "Android Auto: проводное подключение активно"
                ReceiverSession.Wifi -> "Android Auto: беспроводное подключение активно"
                ReceiverSession.Unknown -> "Состояние Android Auto пока неизвестно"
            })
            if (session == ReceiverSession.Wired || session == ReceiverSession.Wifi) {
                Button(onClick = {
                    try { raiseProjection(context) } catch (_: SecurityException) { notice = "Android отклонил команду" }
                }, modifier = mainButton) { Text("Показать проекцию") }
                OutlinedButton(onClick = { open(receiverLink("disconnect")) }) { Text("Отключить телефон") }
            }
        }
    }
    if (notice.isNotEmpty()) Text(notice)
}
