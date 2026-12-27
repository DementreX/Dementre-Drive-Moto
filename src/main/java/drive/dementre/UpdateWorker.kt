package drive.dementre

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.json.JSONException

internal object Updates {
    private const val PERIODIC = "github-updates-periodic"
    private const val AUTOMATIC = "github-updates-startup"
    private const val MANUAL = "github-updates-manual"
    const val NOTIFICATION_ID = 24
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("github-updates", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)

    fun schedule(context: Context) {
        if (!enabled(context)) return
        val periodic = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setInitialDelay(12, TimeUnit.HOURS).setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        val age = System.currentTimeMillis() - prefs(context).getLong("checked", 0)
        if (age !in 0 until TimeUnit.MINUTES.toMillis(30) || hasMissingFile(context)) enqueue(context, manual = false)
    }

    private fun hasMissingFile(context: Context): Boolean {
        val tag = prefs(context).getString("tag", null) ?: return false
        return compareRelease(tag, BuildConfig.VERSION_NAME) != 1 || ready(context) == null
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
        if (enabled) schedule(context) else {
            val manager = WorkManager.getInstance(context)
            manager.cancelUniqueWork(PERIODIC)
            manager.cancelUniqueWork(AUTOMATIC)
            prefs(context).edit().putString("status", "Автоматическая загрузка выключена").apply()
        }
    }

    fun enqueue(context: Context, manual: Boolean) {
        // A user-initiated check must be able to report offline/DNS errors immediately.
        val request = OneTimeWorkRequestBuilder<UpdateWorker>().apply { if (!manual) setConstraints(network) }
            .setInputData(workDataOf("manual" to manual)).build()
        prefs(context).edit().putString("status", if (manual) "Проверяем GitHub…" else "Проверка запланирована, требуется интернет").apply()
        WorkManager.getInstance(context).enqueueUniqueWork(if (manual) MANUAL else AUTOMATIC,
            if (manual) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    fun ready(context: Context): ReleaseApk? {
        val prefs = prefs(context)
        val tag = prefs.getString("tag", null) ?: return null
        if (compareRelease(tag, BuildConfig.VERSION_NAME) != 1) return null
        val hash = prefs.getString("digest", null) ?: return null
        if (!hash.matches(Regex("[0-9a-f]{64}"))) return null
        val release = ReleaseApk(tag, prefs.getLong("size", 0), hash)
        return release.takeIf { File(updateDir(context), it.fileName).isFile }
    }

    fun notifyReady(context: Context, release: ReleaseApk) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("updates", "Обновления приложения", NotificationManager.IMPORTANCE_DEFAULT))
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(context, NOTIFICATION_ID, Intent(context, UpdatesActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTIFICATION_ID, Notification.Builder(context, "updates")
            .setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Обновление Dementre Drive")
            .setContentText("${release.tag} готово к установке").setContentIntent(open).setAutoCancel(true).build())
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private val lock = Mutex()
        internal val running get() = lock.isLocked
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        lock.withLock {
            val ctx = applicationContext
            val manual = inputData.getBoolean("manual", false)
            if (!manual && !Updates.enabled(ctx)) return@withLock Result.success()
            val prefs = Updates.prefs(ctx)
            var downloading = false
            try {
                prefs.edit().putString("status", "Проверяем GitHub…").apply()
                val check = latestUpdate()
                val release = check.release
                if (release == null) {
                    if (check.mirror) {
                        prefs.edit().putString("status", "Основной список GitHub недоступен. В резервном списке нет новой тестовой версии.").apply()
                        return@withLock Result.success()
                    }
                    prefs.edit().remove("tag").remove("digest").remove("size")
                        .putLong("checked", System.currentTimeMillis()).putString("status", "Новых версий нет").apply()
                    ctx.getSystemService(NotificationManager::class.java).cancel(Updates.NOTIFICATION_ID)
                } else {
                    val previous = Updates.ready(ctx)
                    downloading = true
                    prefs.edit().putString("status", "Загружаем и проверяем ${release.tag}…").apply()
                    val apk = stageUpdate(ctx, release) { part ->
                        downloadUpdate(release, part, check.mirror) { percent, mirror ->
                            val source = if (mirror) "Резервная загрузка" else "Загрузка"
                            val message = if (percent == 100) "Проверяем подпись и файл ${release.tag}…"
                                else "$source ${release.tag} · $percent%"
                            prefs.edit().putString("status", message).apply()
                        }
                    }
                    prefs.edit().putString("tag", release.tag).putString("digest", release.sha256).putLong("size", release.size)
                        .putLong("checked", System.currentTimeMillis()).putString("status", "APK проверен").apply()
                    if (!manual) {
                        try { attemptAutoInstall(ctx, release, apk) }
                        catch (_: SecurityException) {
                            prefs.edit().putString("status", "Нужно подтверждение Android").apply()
                        } catch (_: IOException) {
                            prefs.edit().putString("status", "Не удалось запустить автоустановку").apply()
                        } catch (_: IllegalStateException) {
                            prefs.edit().putString("status", "Системный установщик занят").apply()
                        }
                    }
                    if (release != previous && prefs.getInt("session", -1) < 0) Updates.notifyReady(ctx, release)
                }
                // An installer can still hold a URI to the previous verified file.
                val expired = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                updateDir(ctx).listFiles()?.filter { it.name != release?.fileName && it.lastModified() < expired }
                    ?.forEach { it.delete() }
                Result.success()
            } catch (e: CancellationException) { throw e }
            catch (e: IOException) {
                prefs.edit().putString("status", updateFailure(e, downloading)).apply()
                if (!manual && e !is UpdateStorageError && runAttemptCount < 3) Result.retry() else Result.failure()
            } catch (e: InvalidUpdate) {
                prefs.edit().putString("status", e.message).apply()
                Result.failure()
            } catch (_: JSONException) {
                prefs.edit().putString("status", "Не удалось прочитать список релизов GitHub").apply()
                Result.failure()
            }
        }
    }
}
