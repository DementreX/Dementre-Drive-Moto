package drive.dementre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.main.MainActivity
import drive.receiver.CarPlayPhone
import kotlinx.coroutines.*

@Composable
internal fun ProjectionPanel(
    visible: Boolean, motorcycle: Boolean, devices: List<UsbDevice>,
    receiver: CarPlayReceiver = OpenHeadunitCarPlay
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("projection", Context.MODE_PRIVATE) }
    var carPlay by rememberSaveable { mutableStateOf(prefs.getBoolean("carPlay", true)) }
    var wireless by rememberSaveable { mutableStateOf(prefs.getBoolean("wireless", false)) }
    var byAddress by rememberSaveable { mutableStateOf(false) }
    var phone by rememberSaveable { mutableStateOf(prefs.getString("phone", "").orEmpty()) }
    var address by rememberSaveable { mutableStateOf(prefs.getString("address", "").orEmpty()) }
    val comm = remember(context) { App.provide(context).commManager }
    var androidAuto by remember(comm) { mutableStateOf(comm.isConnected) }
    var androidWifi by remember(comm) { mutableStateOf(comm.isWirelessSession) }
    val currentDevices by rememberUpdatedState(devices)
    var state by remember(receiver) { mutableStateOf(receiver.session(devices)) }
    val route by CarPlayPhone.route.collectAsState()
    val call by CarPlayPhone.call.collectAsState()
    var receiving by remember(route) { mutableStateOf(false) }
    var requested by remember(route, receiving, call) { mutableStateOf<Boolean?>(null) }
    var setup by remember(receiver) { mutableStateOf<CarPlaySetup>(CarPlaySetup.Checking) }
    var notice by rememberSaveable { mutableStateOf("") }
    var permissionChange by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(visible, receiver, route) {
        if (!visible) return@LaunchedEffect
        setup = CarPlaySetup.Checking
        setup = receiver.checkSetup(context)
        while (true) {
            state = receiver.session(currentDevices)
            receiving = route?.receivingMedia() == true
            androidAuto = comm.isConnected
            androidWifi = comm.isWirelessSession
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
        if (carPlay) receiver.connect(context, wireless)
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
        permissionChange++
        val required = when {
            carPlay -> receiver.permissions(wireless)
            wireless -> wirelessPermissions(Build.VERSION.SDK_INT)
            else -> emptyList()
        }
        val missing = required.any {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing) notice = "Для Wi-Fi разрешите доступ к ближайшим устройствам. До Android 13 также нужна геолокация."
        else if (carPlay && wireless) scope.launch {
            receiver.receiverAddress?.refresh(context)
            if (carPlay && wireless) start()
        } else start()
    }
    fun requestAndStart() {
        val needed = buildList {
            if (carPlay) addAll(receiver.permissions(wireless))
            else {
                if (wireless) addAll(wirelessPermissions(Build.VERSION.SDK_INT))
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 31 && !wireless) add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (needed.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })
            permissions.launch(needed.toTypedArray())
        else start()
    }

    val mainButton = Modifier.fillMaxWidth().heightIn(min = if (motorcycle) 76.dp else 56.dp)
    val occupied = state.live || androidAuto || state.listening
    val showCarPlay = state.live || (carPlay && !androidAuto) || state.listening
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
            Text(if (showCarPlay) state.status(setup)
                else if (androidAuto) "Android Auto · " + if (androidWifi) "Wi-Fi" else "USB"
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
                val blocked = setup as? CarPlaySetup.Blocked
                when {
                    state.live -> {
                        Button(onClick = { runAction { receiver.show(context); "" } }, modifier = mainButton) {
                            Text("Показать CarPlay")
                        }
                        if (route != null && call == null) {
                            Text(if (receiving) "Музыка с iPhone поступает на Android"
                                else "Нет потока музыки с iPhone. Проверьте, включено ли воспроизведение.")
                            if (!receiving) {
                                OutlinedButton(onClick = {
                                    requested = route?.requestAudio() == true
                                }, enabled = requested != true, modifier = mainButton) {
                                    Text("Вернуть звук в CarPlay")
                                }
                                if (requested == true) Text("Запрос отправлен. Если звук остался на iPhone, остановите CarPlay и подключитесь заново.")
                                if (requested == false) Text("Не удалось отправить запрос. Подождите несколько секунд и повторите.")
                            }
                        }
                    }
                    setup == CarPlaySetup.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    blocked != null && !state.listening -> {
                        Text(blocked.explanation)
                        Button(onClick = { open(receiver.settings(context)) }, modifier = mainButton) {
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
                            receiver.discoveryRequest()?.let { request ->
                                OutlinedButton(onClick = { open(request) }) { Text("Сделать Android видимым") }
                            }
                        }
                    }
                }
                if (state.live || state.listening) {
                    OutlinedButton(onClick = { runAction { receiver.stop(context); "" } }) {
                        Text("Остановить CarPlay")
                    }
                } else if (wireless) {
                    receiver.receiverAddress?.let { ReceiverBluetoothPanel(it, visible, permissionChange, ::open) }
                }
            } else if (androidAuto) {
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
            if (!showCarPlay || setup == CarPlaySetup.Ready) {
                TextButton(onClick = { open(if (showCarPlay) receiver.settings(context) else receiverSettings(context, false)) }) { Text("Настройки приёмника") }
            }
            TextButton(onClick = { open(Intent(context, MainActivity::class.java)) }) {
                Text("Встроенный Open Headunit")
            }
        }
    }
}
