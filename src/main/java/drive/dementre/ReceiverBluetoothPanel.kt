package drive.dementre

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

@Composable
internal fun ReceiverBluetoothPanel(
    source: ReceiverAddress, visible: Boolean, permissionChange: Int, open: (Intent) -> Unit
) {
    val context = LocalContext.current
    var status by remember(source) { mutableStateOf<ReceiverBluetooth?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }

    LaunchedEffect(visible, source, permissionChange, revision) {
        if (visible) status = source.refresh(context)
    }
    DisposableEffect(visible, context) {
        if (!visible) return@DisposableEffect onDispose { }
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Only use the broadcast as a wake-up. Read the actual state back from Android.
                if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) revision++
            }
        }
        ContextCompat.registerReceiver(context, listener, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(listener) }
    }

    HorizontalDivider()
    Text("Bluetooth этого Android", style = MaterialTheme.typography.titleMedium)
    val current = status
    if (current == null) {
        Text("Определяем MAC-адрес…")
        return
    }
    if (current.address != null) {
        Text((if (current.detected) "Определён автоматически · " else "Сохранён · ") + current.address)
    }
    when (current.radio) {
        RadioStatus.ABSENT -> Text("Bluetooth-адаптер недоступен.")
        RadioStatus.PERMISSION -> if (Build.VERSION.SDK_INT >= 31) {
            OutlinedButton(onClick = { permission.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
                Text("Разрешить Bluetooth")
            }
        }
        RadioStatus.OFF -> OutlinedButton(onClick = { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
            Text("Включить Bluetooth")
        }
        RadioStatus.ON -> if (current.address == null) {
            Text("Android скрыл MAC-адрес. Скопируйте адрес Bluetooth в разделе «О телефоне» и укажите его один раз.")
        }
        RadioStatus.UNAVAILABLE -> Text("Не удалось прочитать данные Bluetooth.")
    }
    if (current.radio != RadioStatus.ABSENT) {
        Row {
            TextButton(onClick = { revision++ }) { Text("Проверить ещё раз") }
            TextButton(onClick = { editing = true }) {
                Text(if (current.address == null) "Указать MAC" else "Изменить MAC")
            }
        }
    }
    if (editing) {
        var value by remember { mutableStateOf(current.address.orEmpty()) }
        val valid = value.isBlank() || receiverMac(value) != null
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("MAC Bluetooth этого Android") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Укажите адрес Bluetooth приёмника. Оставьте поле пустым для автоматического определения.")
                    OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true,
                        placeholder = { Text("AA:BB:CC:DD:EE:FF") }, isError = !valid)
                    if (!valid) Text("Проверьте MAC-адрес", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }) {
                        Text("Открыть «О телефоне»")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    source.save(context, value)
                    editing = false
                    revision++
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Отмена") } }
        )
    }
}
