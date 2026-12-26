package drive.dementre.headset

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import drive.dementre.*
import kotlinx.coroutines.launch

@Composable
internal fun ProjectionAudioSetup() {
    val context = LocalContext.current
    if (receiverInstall(context) != ReceiverInstall.Ready) return
    var choose by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun apply(pairing: HeadsetPairing) {
        choose = false
        busy = true
        scope.launch {
            try {
                message = when (applyHeadsetSettings(context, pairing)) {
                    ProfileResult.Applied -> "Open Headunit применил настройки. Подключите Android Auto заново."
                    ProfileResult.ConfigurationDisabled -> "В настройках Open Headunit включите Allow external configuration, затем повторите настройку."
                    ProfileResult.Unconfirmed -> "Приёмник не подтвердил применение всех настроек"
                }
            } catch (_: SecurityException) {
                message = "Android отклонил команду приёмнику"
            } finally { busy = false }
        }
    }
    OutlinedButton(enabled = !busy, onClick = { choose = true }) { Text("Звук гарнитуры в Android Auto") }
    if (message.isNotEmpty()) Text(message)
    if (choose) AlertDialog(
        onDismissRequest = { choose = false },
        title = { Text("Где сопряжена гарнитура?") },
        text = {
            Text("Для экрана Open Headunit включит музыку и подсказки через мультимедийный выход Android и запросит Bluetooth-микрофон. Для телефона отключит эти аудиоканалы и захват микрофона на экране. Для микрофона выдайте разрешения в самом Open Headunit. Параметры применятся к следующему сеансу.")
        },
        confirmButton = { TextButton(onClick = { apply(HeadsetPairing.Display) }) { Text("На экране") } },
        dismissButton = { TextButton(onClick = { apply(HeadsetPairing.Phone) }) { Text("На телефоне") } }
    )
}
