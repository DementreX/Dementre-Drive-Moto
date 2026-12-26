package drive.dementre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File

class UpdateProvider : FileProvider()

private data class UpdateState(val enabled: Boolean, val ready: ReleaseApk?, val status: String)
@Composable
private fun updateState(context: Context): UpdateState {
    fun read() = UpdateState(Updates.enabled(context), Updates.ready(context),
        Updates.prefs(context).getString("status", "Проверка ещё не выполнялась").orEmpty())
    var state by remember { mutableStateOf(read()) }
    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> state = read() }
        Updates.prefs(context).registerOnSharedPreferenceChangeListener(listener)
        state = read()
        onDispose { Updates.prefs(context).unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

@Composable
internal fun UpdateButton() {
    val context = LocalContext.current
    val ready = updateState(context).ready
    OutlinedButton(onClick = { context.startActivity(Intent(context, UpdatesActivity::class.java)) }) {
        Text(ready?.let { "Установить ${it.tag}" } ?: "Обновления с GitHub")
    }
}

class UpdatesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(Modifier.fillMaxSize()) { UpdateScreen() }
        } }
    }

    @Composable
    private fun UpdateScreen() {
        val state = updateState(this)
        val scope = rememberCoroutineScope()
        var message by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        fun install() {
            val release = Updates.ready(this) ?: return
            busy = true
            scope.launch {
                try {
                    val apk = File(updateDir(this@UpdatesActivity), release.fileName)
                    withContext(Dispatchers.IO) { verifyUpdate(this@UpdatesActivity, apk, release) }
                    val uri = FileProvider.getUriForFile(this@UpdatesActivity, "$packageName.updates", apk)
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (e: CancellationException) { throw e }
                catch (e: InvalidUpdate) { message = e.message.orEmpty() }
                catch (_: Exception) { message = "Не удалось открыть проверенный APK. Запустите проверку повторно." }
                finally { busy = false }
            }
        }
        var installAfterGrant by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        var sourceAllowed by remember { mutableStateOf(packageManager.canRequestPackageInstalls()) }
        val allowInstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            sourceAllowed = packageManager.canRequestPackageInstalls()
            if (sourceAllowed && installAfterGrant) install()
            if (!sourceAllowed) message = "Для установки требуется разрешение Android"
            installAfterGrant = false
        }
        fun requestInstallAccess(forCurrentApk: Boolean) {
            installAfterGrant = forCurrentApk
            try {
                allowInstall.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: android.content.ActivityNotFoundException) {
                message = "Разрешите установку из этого источника в настройках Android"
            }
        }
        var notifyAllowed by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifyAllowed = it }
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Обновления с GitHub", style = MaterialTheme.typography.headlineSmall)
            Text("Установлена версия " + BuildConfig.VERSION_NAME)
            Text(if (AppVersion.parse(BuildConfig.VERSION_NAME)?.rc != null) "Канал: тестовые и стабильные релизы"
                else "Канал: стабильные релизы")
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Автообновления", Modifier.weight(1f))
                Switch(checked = state.enabled, onCheckedChange = { Updates.setEnabled(this@UpdatesActivity, it) })
            }
            Text("При запуске и примерно раз в 12 часов приложение проверяет релизы и загружает новый APK при наличии интернета. На Android 12+ приложение запрашивает автоматическую установку, если она разрешена системой. При необходимости Android попросит подтверждение.")
            if (Build.VERSION.SDK_INT >= 31 && state.enabled && !sourceAllowed) {
                OutlinedButton(onClick = { requestInstallAccess(false) }) { Text("Разрешить установку из этого источника") }
            }
            Text(state.status)
            state.ready?.let { release ->
                Button(enabled = !busy, onClick = {
                    message = ""
                    if (packageManager.canRequestPackageInstalls()) install()
                    else requestInstallAccess(true)
                }) { Text("Установить ${release.tag}") }
            }
            OutlinedButton(onClick = { message = ""; Updates.enqueue(this@UpdatesActivity, manual = true) }) { Text("Проверить сейчас") }
            OutlinedButton(onClick = {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)))
                } catch (_: android.content.ActivityNotFoundException) {
                    message = "На устройстве нет браузера для открытия GitHub."
                }
            }) { Text("Открыть релизы в браузере") }
            if (Build.VERSION.SDK_INT >= 33 && !notifyAllowed) {
                OutlinedButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Разрешить уведомления") }
            }
            if (message.isNotEmpty()) Text(message)
            TextButton(onClick = { finish() }) { Text("Вернуться к панели") }
        }
    }
}
