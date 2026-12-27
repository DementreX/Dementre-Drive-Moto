package drive.dementre

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import drive.dementre.headset.HeadsetPanel
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.andrerinas.openheadunit.aap.AapService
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

    private fun exitDrive() {
        if (isFinishing) return
        (application as DriveApplication).cancelLockResume()
        // A service start may still be queued. Never start a new receiver just to close it.
        AapService.instance?.stopForUserExit() ?: stopService(Intent(this, AapService::class.java))
        finishAndRemoveTask()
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
        Updates.schedule(this)
        val prefs = getSharedPreferences("dashboard", Context.MODE_PRIVATE)
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val usb = getSystemService(UsbManager::class.java)
        val audio = getSystemService(AudioManager::class.java)
        setContent {
            BackHandler { exitDrive() }
            var motorcycle by remember { mutableStateOf(prefs.getBoolean("motorcycle", true)) }
            var wifi by remember { mutableStateOf(false) }
            var devices by remember { mutableStateOf(emptyList<android.hardware.usb.UsbDevice>()) }
            LaunchedEffect(dashboardStarted) {
                if (!dashboardStarted) return@LaunchedEffect
                while (true) {
                    wifi = connectivity.allNetworks.any {
                        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    }
                    devices = usb?.deviceList?.values?.sortedBy { it.deviceId }.orEmpty()
                    delay(2000)
                }
            }
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF71E1C5), onPrimary = Color(0xFF062C28),
                surface = Color(0xFF0B151D), surfaceVariant = Color(0xFF1F303D),
                secondaryContainer = Color(0xFF214C4A), onSecondaryContainer = Color(0xFFB7F6E7)
            )) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        DriveHeader(dashboardStarted, motorcycle, setMode = { moto ->
                            motorcycle = moto
                            prefs.edit().putBoolean("motorcycle", moto).apply()
                        }, open = ::openApp)
                        ProjectionPanel(dashboardStarted, motorcycle, devices)
                        HeadsetPanel(dashboardStarted, audio)
                        Text("На этом Android", style = MaterialTheme.typography.titleMedium)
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
                                KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Предыдущий трек",
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "Воспроизведение / пауза",
                                KeyEvent.KEYCODE_MEDIA_NEXT to "Следующий трек"
                            ).forEach { (key, title) ->
                                OutlinedButton(onClick = {
                                    if (AapService.instance?.carPlayMedia?.click(key) == true) return@OutlinedButton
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
                        }
                        UpdateButton()
                        TextButton(onClick = {
                            openApp(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DementreX/Dementre-Drive-Moto")))
                        }) { Text("Исходный код · Open Headunit 4.2.2 · AGPLv3") }
                        OutlinedButton(onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DementreX/Dementre-Drive-Moto/releases"))
                            try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
                                android.widget.Toast.makeText(this@Dashboard, "Установите браузер для просмотра релизов", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }) { Text("Релизы на GitHub") }
                        OutlinedButton(onClick = ::exitDrive, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Text("Выйти из приложения")
                        }
                    }
                }
            }
        }
    }
}
