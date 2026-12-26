package drive.dementre

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal class InvalidUpdate(message: String) : Exception(message)

@Suppress("DEPRECATION")
private fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

@Suppress("DEPRECATION")
private fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28)
    signingInfo?.apkContentsSigners.orEmpty().toSet() else signatures.orEmpty().toSet()

internal fun updateDir(context: Context) = File(context.cacheDir, "updates")

@Suppress("DEPRECATION")
internal suspend fun verifyUpdate(context: Context, apk: File, release: ReleaseApk) {
    if (compareRelease(release.tag, BuildConfig.VERSION_NAME) != 1) throw InvalidUpdate("Эта версия уже установлена или устарела")
    if (apk.length() != release.size) throw InvalidUpdate("Размер APK отличается от указанного GitHub")
    val digest = MessageDigest.getInstance("SHA-256")
    apk.inputStream().buffered().use { input ->
        val buffer = ByteArray(32768)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n == -1) break
            digest.update(buffer, 0, n)
        }
    }
    if (digest.digest().joinToString("") { "%02x".format(it) } != release.sha256)
        throw InvalidUpdate("Контрольная сумма APK отличается от указанной GitHub")
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: throw InvalidUpdate("Android не распознал APK")
    val installed = pm.getPackageInfo(context.packageName, flags)
    if (archive.packageName != installed.packageName || archive.versionName != release.tag.removePrefix("v") ||
        archive.code() <= installed.code()) throw InvalidUpdate("Имя приложения или версия APK не подходят для обновления")
    val currentSigners = installed.signers()
    if (currentSigners.isEmpty() || archive.signers() != currentSigners)
        throw InvalidUpdate("У APK другая подпись. Обновление поверх этой установки невозможно.")
}

internal suspend fun stageUpdate(
    context: Context,
    release: ReleaseApk,
    download: suspend (File) -> Unit = { downloadUpdate(release, it) }
): File {
    val dir = updateDir(context).apply { mkdirs() }
    val ready = File(dir, release.fileName)
    if (ready.isFile) {
        try {
            verifyUpdate(context, ready, release)
            return ready
        } catch (_: InvalidUpdate) { ready.delete() }
    }
    val tmp = File.createTempFile("download-", ".apk", dir)
    try {
        download(tmp)
        verifyUpdate(context, tmp, release)
        if (!tmp.renameTo(ready)) throw IOException("Не удалось сохранить обновление")
        return ready
    } finally { tmp.delete() }
}

private suspend fun downloadUpdate(release: ReleaseApk, tmp: File) {
    val conn = githubConnection("https://github.com/$GITHUB_REPO/releases/download/${release.tag}/${release.name}")
    try {
        if (conn.responseCode != 200) throw IOException("Загрузка APK: HTTP ${conn.responseCode}")
        conn.inputStream.use { input ->
            tmp.outputStream().use { out ->
                val buffer = ByteArray(32768)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n == -1) break
                    total += n
                    if (total > release.size) throw InvalidUpdate("APK превышает ожидаемый размер")
                    out.write(buffer, 0, n)
                }
            }
        }
    } finally { conn.disconnect() }
}
