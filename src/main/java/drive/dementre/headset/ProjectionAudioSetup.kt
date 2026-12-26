package drive.dementre.headset

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.andrerinas.openheadunit.App
import drive.dementre.applyHeadsetSettings

@Composable
internal fun ProjectionAudioSetup() {
    val context = LocalContext.current
    var choose by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun apply(onDisplay: Boolean) {
        choose = false
        applyHeadsetSettings(App.provide(context).settings, onDisplay)
        message = "Настройки сохранены. Подключите Android Auto заново."
    }
    OutlinedButton(onClick = { choose = true }) { Text("Звук гарнитуры в Android Auto") }
    if (message.isNotEmpty()) Text(message)
    if (choose) AlertDialog(
        onDismissRequest = { choose = false },
        title = { Text("Где сопряжена гарнитура?") },
        text = {
            Text("При сопряжении с экраном музыку и подсказки воспроизводит Android на экране. Для голосового ввода он запрашивает Bluetooth-микрофон. При сопряжении с телефоном эти каналы на экране отключаются. При запуске CarPlay звук всегда проходит через экран.")
        },
        confirmButton = { TextButton(onClick = { apply(true) }) { Text("На экране") } },
        dismissButton = { TextButton(onClick = { apply(false) }) { Text("На телефоне") } }
    )
}
