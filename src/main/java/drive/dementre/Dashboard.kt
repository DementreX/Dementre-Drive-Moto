package drive.dementre

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

class Dashboard : ComponentActivity() {
    private var dashboardStarted by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        dashboardStarted = true
    }

    override fun onStop() {
        dashboardStarted = false
        super.onStop()
    }

    private fun openApp(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, "Подходящее приложение не установлено", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("dashboard", Context.MODE_PRIVATE)
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val usb = getSystemService(UsbManager::class.java)
        val audio = getSystemService(AudioManager::class.java)
        setContent {
            var motorcycle by remember { mutableStateOf(prefs.getBoolean("motorcycle", false)) }
            var wifi by remember { mutableStateOf(false) }
            var devices by remember { mutableStateOf(emptyList<android.hardware.usb.UsbDevice>()) }
            var headset by remember { mutableStateOf(false) }
            LaunchedEffect(dashboardStarted) {
                if (!dashboardStarted) return@LaunchedEffect
                while (true) {
                    wifi = connectivity.allNetworks.any {
                        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    }
                    devices = usb?.deviceList?.values?.sortedBy { it.deviceId }.orEmpty()
                    headset = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                    }
                    delay(2000)
                }
            }
            var update by remember { mutableStateOf(ReleaseInfo("Проверка обновлений…")) }
            LaunchedEffect(Unit) {
                update = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    checkRelease()
                }
            }
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Dementre Drive", style = MaterialTheme.typography.headlineLarge)
                        Text(if (motorcycle) "Motorcycle Mode" else "Car Mode")
                        Button(onClick = {
                            motorcycle = !motorcycle
                            prefs.edit().putBoolean("motorcycle", motorcycle).apply()
                        }, modifier = Modifier.heightIn(min = if (motorcycle) 72.dp else 48.dp)) {
                            Text(if (motorcycle) "Перейти в Car Mode" else "Перейти в Motorcycle Mode")
                        }
                        ProjectionPanel(dashboardStarted, motorcycle)
                        Button(onClick = {
                            openApp(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")))
                        }, modifier = Modifier.fillMaxWidth().heightIn(min = if (motorcycle) 84.dp else 48.dp)) {
                            Text("Навигация")
                        }
                        Button(onClick = {
                            openApp(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
                        }, modifier = Modifier.fillMaxWidth().heightIn(min = if (motorcycle) 84.dp else 48.dp)) {
                            Text("Музыка")
                        }
                        if (motorcycle) {
                            Text("Управление плеером", style = MaterialTheme.typography.titleMedium)
                            listOf(
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "Воспроизведение / пауза",
                                KeyEvent.KEYCODE_MEDIA_NEXT to "Следующий трек"
                            ).forEach { (key, title) ->
                                OutlinedButton(onClick = {
                                    val now = SystemClock.uptimeMillis()
                                    audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0))
                                    audio.dispatchMediaKeyEvent(KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, key, 0))
                                }, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)) { Text(title) }
                            }
                        }
                        var diagnostics by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                        OutlinedButton(onClick = { diagnostics = !diagnostics }) {
                            Text(if (diagnostics) "Скрыть диагностику" else "Диагностика подключения")
                        }
                        if (diagnostics) {
                            Text(if (wifi) "Wi-Fi подключён" else "Wi-Fi отключён")
                            WifiPanel(connectivity)
                            Text("Обнаружено USB-устройств: " + devices.size)
                            if (usb != null) devices.forEach { device ->
                                key(device.deviceId) { UsbPanel(usb, device) }
                            }
                            Text(if (headset) "Bluetooth-аудиоустройство доступно" else "Bluetooth-аудиоустройство не обнаружено")
                        }
                        Text(update.message)
                        update.tag?.let { InstallUpdate(it) }
                        OutlinedButton(onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DementreX/Dementre-Drive-Moto/releases"))
                            try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
                                android.widget.Toast.makeText(this@Dashboard, "Установите браузер для просмотра релизов", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }) { Text("Релизы на GitHub") }
                    }
                }
            }
        }
    }
}
