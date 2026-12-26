package drive.dementre

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * Ask Android for a self-update. If the OS requires interaction, keep the verified file for
 * the foreground installer. Never raise an activity from a background worker.
 */
internal suspend fun attemptAutoInstall(context: Context, release: ReleaseApk, apk: File) {
    if (Build.VERSION.SDK_INT < 31 || !Updates.enabled(context) || !context.packageManager.canRequestPackageInstalls()) return
    val prefs = Updates.prefs(context)
    val installer = context.packageManager.packageInstaller
    if (prefs.getString("manualDigest", null) == release.sha256) return
    val oldId = prefs.getInt("session", -1)
    if (oldId >= 0 && installer.getSessionInfo(oldId) != null) return

    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(release.size)
        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    }
    val sessionId = installer.createSession(params)
    var committed = false
    try {
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, release.size).use { out ->
                apk.inputStream().use { input ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n == -1) break
                        out.write(buffer, 0, n)
                    }
                }
                session.fsync(out)
            }
            if (!Updates.enabled(context)) return
            val callback = Intent(context, UpdateInstallResult::class.java).putExtra("digest", release.sha256)
            // PackageInstaller supplies EXTRA_STATUS at send time. Limit the mutable PI to our own receiver.
            val sender = PendingIntent.getBroadcast(context, sessionId, callback,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            prefs.edit().putInt("session", sessionId).putString("status", "Обновление передано Android").commit()
            session.commit(sender.intentSender)
            committed = true
        }
    } finally {
        if (!committed) {
            runCatching { installer.abandonSession(sessionId) }
            prefs.edit().remove("session").apply()
        }
    }
}

class UpdateInstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Updates.prefs(context)
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (session < 0 || prefs.getInt("session", -1) != session) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val edit = prefs.edit().remove("session")
        if (status == PackageInstaller.STATUS_SUCCESS) {
            edit.remove("manualDigest").remove("tag").remove("size").remove("digest")
                .putString("status", "Обновление установлено").apply()
            context.getSystemService(NotificationManager::class.java).cancel(Updates.NOTIFICATION_ID)
        } else {
            edit.putString("manualDigest", intent.getStringExtra("digest")).putString("status",
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) "Android запрашивает подтверждение установки"
                else "Автоустановка не завершена. Откройте установщик Android").apply()
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                // A fresh user-initiated installation from the staged APK will provide the system prompt.
                runCatching { context.packageManager.packageInstaller.abandonSession(session) }
            }
            Updates.ready(context)?.let { Updates.notifyReady(context, it) }
        }
    }
}
