package drive.dementre

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

@Suppress("DEPRECATION")
private fun fetchUpdate(context: Context, tag: String): File {
    require(compareRelease(tag, BuildConfig.VERSION_NAME) == 1)
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    val temp = File.createTempFile("update-", ".part", dir)
    val url = URL("https://github.com/DementreX/Dementre-Drive-Moto/releases/download/" + tag + "/DementreDrive.apk")
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 20000
        check(connection.responseCode == 200)
        connection.inputStream.use { input ->
            temp.outputStream().use { output ->
                val buffer = ByteArray(32768)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    check(total <= 150L * 1024 * 1024)
                    output.write(buffer, 0, count)
                }
            }
        }
        val pm = context.packageManager
        val archive = checkNotNull(pm.getPackageArchiveInfo(temp.path, PackageManager.GET_SIGNATURES))
        val current = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        check(archive.packageName == current.packageName && archive.versionCode > current.versionCode)
        check(archive.versionName == tag.removePrefix("v"))
        val signers = current.signatures.orEmpty().toSet()
        check(signers.isNotEmpty() && signers == archive.signatures.orEmpty().toSet())
        return File(dir, "DementreDrive-" + tag + ".apk").also { check(temp.renameTo(it)) }
    } finally {
        connection.disconnect()
        temp.delete()
    }
}

@Composable
internal fun InstallUpdate(tag: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(tag) { mutableStateOf(false) }
    var message by remember(tag) { mutableStateOf("") }
    OutlinedButton(enabled = !busy, onClick = {
        busy = true
        scope.launch {
            try {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.packageName)))
                    message = "После выдачи разрешения нажмите кнопку ещё раз"
                } else {
                    val apk = withContext(Dispatchers.IO) { fetchUpdate(context, tag) }
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
                    context.startActivity(Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    message = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Не удалось получить, проверить или открыть APK"
            } finally {
                busy = false
            }
        }
    }) { Text(if (busy) "Подготовка обновления…" else "Установить обновление") }
    if (message.isNotEmpty()) Text(message)
}
