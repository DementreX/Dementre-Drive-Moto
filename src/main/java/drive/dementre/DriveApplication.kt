package drive.dementre

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import com.andrerinas.openheadunit.App
import drive.dementre.headset.ProjectionRouteBinding
import drive.receiver.ProjectionOutput

class DriveApplication : App() {
    override fun onCreate() {
        super.onCreate()
        ProjectionOutput.bind = { track -> ProjectionRouteBinding.attach(this, track) }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        super.onActivityCreated(activity, savedInstanceState)
        // Android ignores this on hidden windows. Never change the system timeout or acquire a wake lock.
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
