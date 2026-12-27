package drive.dementre.headset

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.andrerinas.openheadunit.aap.AapService
import drive.receiver.CarPlayPhone
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

@Composable
internal fun HeadsetPanel(visible: Boolean, audio: AudioManager) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Свернуть гарнитуры" else "Bluetooth-гарнитуры")
    }
    if (expanded) HeadsetControls(visible, audio)
}

// Serialize probes across navigation and activity recreation while an old route is being released.
private val checkLock = Mutex()

private data class Check(val microphone: Boolean, val port: HeadsetPort)

@Composable
private fun HeadsetControls(visible: Boolean, audio: AudioManager) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("headset-routes", Context.MODE_PRIVATE) }
    var mediaKey by remember { mutableStateOf(prefs.getString("media", null) ?: ProjectionRouteBinding.transientMedia) }
    var voiceKey by remember { mutableStateOf(prefs.getString("voice", null) ?: CarPlayVoice.transientVoice) }
    var calls by remember { mutableStateOf(CarPlayVoice.enabled(context)) }
    val call by CarPlayPhone.call.collectAsState()
    val voiceStatus by CarPlayVoice.status.collectAsState()
    var media by remember { mutableStateOf(emptyList<HeadsetPort>()) }
    var voice by remember { mutableStateOf(emptyList<HeadsetPort>()) }
    var check by remember { mutableStateOf<Check?>(null) }
    var result by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var canReadNames by remember { mutableStateOf(false) }
    fun enableCalls(enabled: Boolean) {
        if (enabled) {
            val selected = selectedPort(voice, voiceKey)
            if (selected == null) {
                result = "Выберите голосовой профиль гарнитуры"
                return
            }
            voiceKey = selected.key
            CarPlayVoice.transientVoice = selected.key.takeIf { selected.address == null }
            prefs.edit().putString("voice", selected.key.takeIf { selected.address != null }).apply()
        }
        prefs.edit().putBoolean(CarPlayVoice.ENABLED, enabled).apply()
        calls = enabled
        if (!enabled) {
            CarPlayVoice.stop()
            HeadsetConnectionService.clear()
        }
        result = ""
    }
    val callPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            (Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED)) enableCalls(true)
        else result = "Для звонков разрешите доступ к микрофону и Bluetooth"
    }
    val namesPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        refresh++
        if (!allowed) result = "Android скрыл Bluetooth-имена. Выбор по аудиомаршруту остаётся доступен."
    }
    var pendingMic by rememberSaveable { mutableStateOf<String?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val port = voice.singleOrNull { it.key == pendingMic }
        pendingMic = null
        if (!allowed) result = "Для проверки микрофона нужно разрешение на запись звука"
        else if (port == null) result = "Гарнитура отключена"
        else { result = ""; check = Check(true, port) }
    }

    DisposableEffect(visible, refresh) {
        if (!visible) return@DisposableEffect onDispose { }
        fun refreshRoutes() {
            canReadNames = Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(
                Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            val voices = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices else outputs
            fun describe(devices: List<AudioDeviceInfo>) = devices.mapNotNull { it.describeHeadset(context, canReadNames) }
                .sortedWith(compareBy({ it.label }, { it.profile }, { it.id })).distinctBy { it.key }
            media = describe(outputs).filter { it.profile != Profile.HandsFree }
            voice = describe(voices).filter { it.profile != Profile.Stereo }
            check?.let { active ->
                if ((if (active.microphone) voice else media).none { it.id == active.port.id }) {
                    check = null
                    result = "Гарнитура отключилась во время проверки"
                }
            }
        }
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refreshRoutes()
            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = refreshRoutes()
        }
        audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        refreshRoutes()
        onDispose { audio.unregisterAudioDeviceCallback(callback) }
    }
    LaunchedEffect(visible, check) {
        val active = check ?: return@LaunchedEffect
        if (!visible) { result = "Проверка остановлена"; check = null; return@LaunchedEffect }
        try {
            result = withContext(Dispatchers.IO) {
                checkLock.withLock {
                    if (active.microphone) voiceLock.withLock { checkMicrophone(audio, active.port) }
                    else checkOutput(audio, active.port)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            result = e.message ?: "Не удалось проверить аудиомаршрут"
        } catch (_: SecurityException) {
            result = "Android не разрешил использовать аудиоустройство"
        } catch (_: RuntimeException) {
            result = "Аудиоустройство недоступно. Проверьте подключение и повторите."
        }
        check = null
    }

    Text("Сопрягите гарнитуру с этим Android. Выбранный выход используется для музыки и навигации проекции. Для FODSPORTS выберите режим Phone pairing в инструкции вашей модели.")
    AapService.instance?.carPlayMedia?.let { controls ->
        val last by controls.status.collectAsState()
        val command = last
        if (command == null) {
            Text("Для проверки кнопок запустите музыку в CarPlay и нажмите кнопку гарнитуры.")
        } else {
            val name = when (command.key) {
                KeyEvent.KEYCODE_CALL -> "Ответить"
                KeyEvent.KEYCODE_ENDCALL -> "Завершить вызов"
                KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> "Пауза"
                KeyEvent.KEYCODE_MEDIA_PLAY -> "Воспроизведение"
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> "Следующий трек"
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> "Предыдущий трек"
                else -> "Воспроизведение / пауза"
            }
            val state = if (command.accepted) "В очереди CarPlay" else "Ошибка отправки в CarPlay"
            Text("Команда №${command.count} · $name · $state")
        }
    }
    OutlinedButton(onClick = {
        try { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        catch (_: ActivityNotFoundException) { result = "Откройте настройки Bluetooth через системное меню" }
    }) { Text("Настройки Bluetooth") }
    if (Build.VERSION.SDK_INT >= 31 && !canReadNames) {
        OutlinedButton(onClick = { namesPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
            Text("Разрешить показ Bluetooth-имён")
        }
    }
    ProjectionAudioSetup()
    fun choose(pref: String, port: HeadsetPort) {
        if (pref == "media") {
            mediaKey = port.key
            ProjectionRouteBinding.transientMedia = port.key.takeIf { port.address == null }
        } else {
            voiceKey = port.key
            CarPlayVoice.transientVoice = port.key.takeIf { port.address == null }
        }
        prefs.edit().putString(pref, port.key.takeIf { port.address != null }).apply {
            if (pref == "media") putLong("mediaChange", System.nanoTime())
        }.apply()
        result = ""
    }
    val output = selectedPort(media, mediaKey)
    val mic = selectedPort(voice, voiceKey)
    PortList("Музыка и навигация", media, output, mediaKey, check == null) { choose("media", it) }
    if (mediaKey != null) {
        OutlinedButton(onClick = {
            mediaKey = null
            ProjectionRouteBinding.transientMedia = null
            prefs.edit().remove("media").putLong("mediaChange", System.nanoTime()).apply()
        }) { Text("Вернуть системный выход") }
    }
    if (output != null) OutlinedButton(enabled = check == null && call == null, onClick = {
        result = ""; check = Check(false, output)
    }) { Text("Проверить звук") }
    PortList("Голосовая связь", voice, mic, voiceKey, check == null && call == null) { choose("voice", it) }
    Text("Звонки CarPlay через гарнитуру", style = MaterialTheme.typography.titleMedium)
    Text("Выберите голосовой профиль FODSPORTS (SCO или LE Audio). При звонке кнопка гарнитуры отвечает и завершает разговор. Голос передаётся на iPhone без сохранения записи.")
    OutlinedButton(enabled = calls || (mic != null && check == null && call == null), onClick = {
        if (calls) enableCalls(false)
        else callPermissions.launch(if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.RECORD_AUDIO))
    }) { Text(if (calls) "Отключить звонки CarPlay" else "Включить звонки CarPlay") }
    if (calls && voiceStatus.isNotEmpty()) Text(voiceStatus)
    if (mic != null) OutlinedButton(enabled = check == null && call == null, onClick = {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            result = ""; check = Check(true, mic)
        } else {
            pendingMic = mic.key
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }) { Text("Проверить микрофон") }
    if (check != null) {
        Text(if (check?.microphone == true) "Говорите в микрофон гарнитуры…" else "Проверяем вывод сигнала…")
        OutlinedButton(onClick = { check = null; result = "Проверка остановлена" }) { Text("Остановить") }
    }
    if (result.isNotEmpty()) Text(result)
}

@Composable
private fun PortList(title: String, ports: List<HeadsetPort>, chosen: HeadsetPort?, key: String?,
                     enabled: Boolean, select: (HeadsetPort) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    if (key != null && chosen == null) Text("Ожидание выбранной гарнитуры")
    else if (ports.isEmpty()) Text("Нет доступного Bluetooth-маршрута")
    for (port in ports) {
        FilterChip(selected = chosen == port, enabled = enabled, onClick = { select(port) }, label = {
            Text("${port.label} · ${port.profile.title} · ${port.address?.takeLast(5) ?: "№" + port.id}")
        })
    }
}
