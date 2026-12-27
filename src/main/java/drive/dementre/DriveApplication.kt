package drive.dementre

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import drive.dementre.headset.ProjectionRouteBinding
import drive.dementre.headset.CarPlayVoice
import drive.dementre.headset.HeadsetConnectionService
import drive.receiver.ProjectionOutput
import drive.receiver.ScreenLockOwner

class DriveApplication : App(), ScreenLockOwner {
    private lateinit var screenLock: ScreenLock
    override val receiverSuspended get() = ::screenLock.isInitialized && screenLock.suspended
    override fun cancelLockResume() = screenLock.cancel()

    override fun onCreate() {
        super.onCreate()
        screenLock = ScreenLock(this).also { it.register() }
        ProjectionOutput.bind = { track -> ProjectionRouteBinding.attach(this, track) }
        CarPlayVoice.install(this)
        HeadsetConnectionService.observe(this)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        super.onActivityCreated(activity, savedInstanceState)
        // Android ignores this on hidden windows. Never change the system timeout or acquire a wake lock.
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onActivityStarted(activity: Activity) {
        super.onActivityStarted(activity)
        if (activity is CarPlayNativeActivity) activity.showSpeed(true)
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity is CarPlayNativeActivity) activity.showSpeed(false)
        super.onActivityStopped(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        super.onActivityResumed(activity)
        screenLock.resumed(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        screenLock.paused(activity)
        super.onActivityPaused(activity)
    }

    override fun onActivityDestroyed(activity: Activity) {
        screenLock.destroyed(activity)
        super.onActivityDestroyed(activity)
    }
}
