package drive.dementre

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbPolicy
import com.andrerinas.openheadunit.main.MainActivity
import kotlinx.coroutines.*

internal fun carPlayStatus(state: ProjectionState, plugged: Boolean): String = when (state.carPlay) {
    Phase.Idle -> when {
        state.listening -> "Приём по Wi-Fi включён"
        plugged -> "Устройство Apple подключено по USB"
        else -> "Ожидание iPhone"
    }
    Phase.AwaitReenumeration, Phase.AwaitSecondPermission -> "Разрешите iPhone повторный доступ к USB"
    Phase.Opening, Phase.Pairing -> "Подтвердите доверие на iPhone"
    Phase.Iap2, Phase.Authenticating -> "Проверка подключения CarPlay"
    Phase.StartSent, Phase.NetworkUp, Phase.AirPlay -> "Ожидание первого кадра"
    Phase.Streaming -> if (state.wireless) "CarPlay по Wi-Fi" else "CarPlay по USB"
    is Phase.Ended -> "Сеанс завершён · ${state.carPlay.reason}"
}

@Composable
internal fun ProjectionPanel(visible: Boolean, motorcycle: Boolean, devices: List<UsbDevice>) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("projection", Context.MODE_PRIVATE) }
    var carPlay by rememberSaveable { mutableStateOf(prefs.getBoolean("carPlay", true)) }
    var wireless by rememberSaveable { mutableStateOf(prefs.getBoolean("wireless", false)) }
    var byAddress by rememberSaveable { mutableStateOf(false) }
    var phone by rememberSaveable { mutableStateOf(prefs.getString("phone", "").orEmpty()) }
    var address by rememberSaveable { mutableStateOf(prefs.getString("address", "").orEmpty()) }
    var state by remember { mutableStateOf(currentProjection(context)) }
    var identity by remember { mutableStateOf<Boolean?>(null) }
    var notice by rememberSaveable { mutableStateOf("") }
    val plugged = devices.any { IphoneUsbPolicy.isIphone(it.vendorId, it.productId, it.productName) }

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        identity = withContext(Dispatchers.IO) {
            try { CarPlayIdentityFile.isValid(context, { Base64.decode(it, Base64.DEFAULT) }) }
            catch (_: Exception) { false }
        }
        while (true) {
            state = currentProjection(context)
            delay(1000)
        }
    }

    LaunchedEffect(state.listening, state.live) {
        if (state.live || state.listening) notice = ""
    }

    fun runAction(block: () -> String) {
        notice = try { block() }
        catch (_: SecurityException) { "Android запретил подключение. Проверьте разрешения приложения." }
        catch (_: android.content.ActivityNotFoundException) { "Экран недоступен на этом устройстве" }
        catch (_: IllegalStateException) { "Не удалось запустить приёмник. Откройте приложение и повторите." }
    }
    fun open(intent: Intent) = runAction { context.startActivity(intent); "" }

    fun start() = runAction {
        if (carPlay) connectCarPlay(context, wireless)
        else {
            prepareAndroidAuto(context, wireless, byAddress)
            prefs.edit().putString("address", address.trim()).putString("phone", phone.trim()).apply()
            context.startActivity(when {
                !wireless -> receiverLink(context, "connect")
                byAddress -> receiverLink(context, "connect", "ip", address)
                else -> receiverLink(context, "connect", "device_name", phone)
            })
            ""
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val missing = wireless && wirelessPermissions(Build.VERSION.SDK_INT).any {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing) notice = "Для Wi-Fi разрешите доступ к ближайшим устройствам. До Android 13 также нужна геолокация."
        else start()
    }
    fun requestAndStart() {
        val needed = buildList {
            if (wireless) addAll(wirelessPermissions(Build.VERSION.SDK_INT))
            if (!carPlay) {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 31 && !wireless) add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (needed.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })
            permissions.launch(needed.toTypedArray())
        else start()
    }

    val mainButton = Modifier.fillMaxWidth().heightIn(min = if (motorcycle) 76.dp else 56.dp)
    val occupied = state.live || state.androidAuto || state.listening
    val showCarPlay = state.live || (carPlay && !state.androidAuto) || state.listening
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to "CarPlay", false to "Android Auto").forEach { (apple, label) ->
                    FilterChip(selected = showCarPlay == apple, enabled = !occupied, modifier = Modifier.weight(1f),
                        onClick = {
                            carPlay = apple
                            prefs.edit().putBoolean("carPlay", apple).apply()
                            notice = ""
                        }, label = { Text(label) })
                }
            }
            Text(if (showCarPlay) carPlayStatus(state, plugged)
                else if (state.androidAuto) "Android Auto · " + if (state.androidWifi) "Wi-Fi" else "USB"
                else "Ожидание Android", style = MaterialTheme.typography.titleLarge)
            if (!occupied) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to "USB", true to "Wi-Fi").forEach { (radio, label) ->
                        FilterChip(selected = wireless == radio, onClick = {
                            wireless = radio
                            prefs.edit().putBoolean("wireless", radio).apply()
                            notice = ""
                        }, label = { Text(label) })
                    }
                }
            }
            if (showCarPlay) {
                when {
                    state.live -> Button(onClick = { runAction { connectCarPlay(context, state.wireless) } }, modifier = mainButton) { Text("Показать CarPlay") }
                    identity == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    identity != true -> {
                        Text("Для подключения без адаптера нужна ваша Apple MFi Identity. Импортируйте её в разделе CarPlay встроенного приёмника.")
                        Button(onClick = { open(receiverSettings(context, true)) }, modifier = mainButton) {
                            Text("Настроить CarPlay")
                        }
                    }
                    else -> {
                        Text(if (wireless || state.listening)
                            "Включите Siri, Bluetooth и Wi-Fi на iPhone. Разрешите обнаружение этого Android и выберите его в настройках CarPlay на iPhone. Нужен Wi-Fi 5 ГГц."
                        else "Включите Siri. Подключите разблокированный iPhone к USB Host этого Android кабелем передачи данных.")
                        if (!state.listening) Button(onClick = { requestAndStart() }, modifier = mainButton) {
                            Text(if (wireless) "Включить CarPlay по Wi-Fi" else "Подключить iPhone по USB")
                        }
                        if (state.listening) {
                            OutlinedButton(onClick = {
                                open(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
                            }) { Text("Сделать Android видимым") }
                        }
                    }
                }
                if (state.live || state.listening) {
                    OutlinedButton(onClick = { runAction { sendReceiverCommand(context, AapService.ACTION_STOP_SERVICE); "" } }) {
                        Text("Остановить CarPlay")
                    }
                }
            } else if (state.androidAuto) {
                Button(onClick = { runAction { sendReceiverCommand(context, AapService.ACTION_RAISE_PROJECTION); "" } },
                    modifier = mainButton) { Text("Показать проекцию") }
                OutlinedButton(onClick = { open(receiverLink(context, "disconnect")) }) { Text("Отключить телефон") }
            } else {
                if (wireless) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !byAddress, onClick = { byAddress = false }, label = { Text("Bluetooth") })
                        FilterChip(selected = byAddress, onClick = { byAddress = true }, label = { Text("По IP") })
                    }
                    if (byAddress) {
                        Text("Запустите сервер головного устройства в настройках разработчика Android Auto. Подключите оба устройства к одной сети.")
                        OutlinedTextField(value = address, onValueChange = { address = it }, singleLine = true,
                            label = { Text("IPv4 телефона") })
                    } else {
                        Text("Сопрягите телефон с этим Android через Bluetooth.")
                        OutlinedTextField(value = phone, onValueChange = { phone = it }, singleLine = true,
                            label = { Text("Имя телефона") })
                    }
                } else Text("Подключите телефон с Android Auto кабелем передачи данных и разрешите доступ к USB.")
                Button(onClick = { requestAndStart() },
                    enabled = !wireless || (if (byAddress) validPhoneAddress(address) else phone.isNotBlank()),
                    modifier = mainButton) { Text("Подключить Android Auto") }
            }
            if (notice.isNotEmpty()) Text(notice)
            if (!showCarPlay || identity == true) {
                TextButton(onClick = { open(receiverSettings(context, showCarPlay)) }) { Text("Настройки приёмника") }
            }
            TextButton(onClick = { open(Intent(context, MainActivity::class.java)) }) {
                Text("Встроенный Open Headunit")
            }
        }
    }
}
