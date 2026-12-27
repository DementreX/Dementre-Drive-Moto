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

class DriveApplication : App() {
    override fun onCreate() {
        super.onCreate()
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
}
