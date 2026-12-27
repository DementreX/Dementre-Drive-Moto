package drive.dementre

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeManager
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
import com.andrerinas.openheadunit.location.GpsLocationService
import com.andrerinas.openheadunit.main.FloatingButtonManager
import drive.dementre.headset.CarPlayVoice
import drive.dementre.headset.HeadsetConnectionService
import kotlin.system.exitProcess

/** Leave the task with Android. No polling service, alarms or overlay on the lock screen. */
internal class ScreenLock(private val app: DriveApplication) : BroadcastReceiver() {
    private val power = app.getSystemService(PowerManager::class.java)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = app.getSharedPreferences("lock-session", Context.MODE_PRIVATE)
    private val boot = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private var foreground: Activity? = null
    private var driveTask: Int? = null
    private var waitingForUsb: CarPlayNativeManager? = null
    private var stoppingAt: Long? = null
    private val check = Runnable { advance() }
    @Volatile private var pending: LockSession? = readSession()
    val suspended: Boolean get() = pending != null

    private fun readSession(): LockSession? {
        val task = prefs.getInt("task", -1)
        if (task < 0 || prefs.getInt("boot", -2) != boot) return null
        val mode = LockSession.Mode.entries.find { it.name == prefs.getString("mode", null) } ?: return null
        return LockSession(task, boot, mode)
    }

    fun register() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(app, this, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_SCREEN_OFF) sleep() else schedule()
    }

    fun resumed(activity: Activity) {
        if (activity is Dashboard || activity is CarPlayNativeActivity) driveTask = activity.taskId
        foreground = activity
        schedule()
    }

    fun paused(activity: Activity) {
        if (foreground === activity) foreground = null
        if (!power.isInteractive) sleep()
    }

    fun destroyed(activity: Activity) {
        if (activity.isFinishing && activity is Dashboard && activity.taskId == driveTask) driveTask = null
    }

    private fun sleep() {
        if (pending != null) return
        val task = driveTask ?: return
        val service = AapService.instance
        val wired = service?.carPlayNativeManagerIfMade
        val radio = service?.carPlayWirelessManagerIfMade
        val phase = wired?.phase?.value
        val mode = LockSession.capture(
            radio?.isLive == true, radio?.isListening == true, radio?.stoppedByUser == true,
            wired?.isLive == true || (phase != null && phase != Phase.Idle && phase !is Phase.Ended),
            wired?.userExited == true
        )
        // Never stop an unrelated Android Auto session, or an updater running without the UI.
        if (mode == LockSession.Mode.PANEL && (App.provide(app).commManager.isBusy ||
                (service == null && !App.hasStartedActivity))) return
        pending = LockSession(task, boot, mode)
        stoppingAt = SystemClock.elapsedRealtime()
        waitingForUsb = wired
        prefs.edit().putInt("task", task).putInt("boot", boot).putString("mode", mode.name).apply()
        CarPlayVoice.stop()
        HeadsetConnectionService.clear()
        service?.stopForScreenLock()
        app.stopService(GpsLocationService.intent(app))
        FloatingButtonManager.removeOverlay(app)
        schedule(400)
    }

    fun cancel() {
        if (pending == null) return
        pending = null
        waitingForUsb = null
        stoppingAt = null
        handler.removeCallbacks(check)
        prefs.edit().clear().apply()
    }

    private fun schedule(delay: Long = 0L) {
        if (pending == null) return
        handler.removeCallbacks(check)
        handler.postDelayed(check, delay)
    }

    private fun advance() {
        val session = pending ?: return
        val age = stoppingAt?.let { SystemClock.elapsedRealtime() - it }
        val activity = foreground?.takeUnless { it.isFinishing || it.isDestroyed }
        val phase = waitingForUsb?.phase?.value
        val draining = AapService.instance != null || (phase != null && phase != Phase.Idle && phase !is Phase.Ended)
        val closing = age != null && (age < 400 || draining)
        val interactive = power.isInteractive
        when (session.next(
            closing, interactive, !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked,
            activity?.taskId, activity is CarPlayNativeActivity, age != null, App.hasStartedActivity
        )) {
            LockSession.Action.WAIT -> {
                // A quick unlock must wait for the previous network to be released. End polling
                // when the screen is asleep. The next lifecycle or unlock event starts it again.
                if (age != null && age < 7000 && (closing || !interactive)) schedule(120)
            }
            LockSession.Action.EXIT_PROCESS -> {
                // Flush pending preference writes before ending this process. Android owns the
                // stopped task and can recreate its activity when the user returns.
                if (UpdateWorker.running) {
                    if (age != null && age < 30_000) schedule(500)
                } else if (prefs.edit().commit() && !power.isInteractive) {
                    exitProcess(0)
                }
            }
            LockSession.Action.CANCEL -> cancel()
            LockSession.Action.RETURN_TO_PANEL -> {
                val screen = requireNotNull(activity)
                screen.startActivity(Intent(screen, Dashboard::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                screen.finish()
            }
            LockSession.Action.RESUME -> {
                cancel()
                if (session.mode == LockSession.Mode.PANEL) return
                val result = try {
                    OpenHeadunitCarPlay.connect(requireNotNull(activity), session.mode == LockSession.Mode.WIFI)
                } catch (_: RuntimeException) {
                    "Не удалось возобновить CarPlay. Подключитесь с главной панели."
                }
                if (result.isNotEmpty()) Toast.makeText(app, result, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
