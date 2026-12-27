package drive.dementre

import android.app.ActivityManager
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.app.UsbAttachedActivity
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiverExitTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun awaitService(running: Boolean) {
        val end = SystemClock.elapsedRealtime() + 8000
        while ((AapService.instance != null) != running && SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(50)
        }
        instrumentation.waitForIdleSync()
        assertEquals("Unexpected receiver service state", running, AapService.instance != null)
    }

    private fun checkExit(exit: (ActivityScenario<Dashboard>) -> Unit) {
        val settings = App.provide(context).settings
        val platform = settings.projectionPlatform
        val modes = settings.connectionModes
        try {
            settings.projectionPlatform = Settings.ProjectionPlatform.CARPLAY
            settings.connectionModes = setOf(Settings.ConnectionMode.USB)
            ActivityScenario.launch(Dashboard::class.java).use { screen ->
                screen.onActivity { sendReceiverCommand(it, AapService.ACTION_CHECK_USB) }
                awaitService(true)
                val service = requireNotNull(AapService.instance)
                lateinit var manager: CarPlayWirelessManager
                screen.onActivity {
                    manager = requireNotNull(service.carPlayWirelessManager)
                    service.onTaskRemoved(Intent(it, UsbAttachedActivity::class.java))
                }
                screen.moveToState(Lifecycle.State.CREATED)
                screen.moveToState(Lifecycle.State.RESUMED)
                screen.recreate()
                assertSame(service, AapService.instance)
                assertFalse(manager.stoppedByUser)
                exit(screen)
                awaitService(false)
                assertTrue(manager.stoppedByUser)
                assertFalse(manager.isListening)
                assertFalse(manager.start())
                SystemClock.sleep(500)
                assertNull(AapService.instance)
            }
        } finally {
            instrumentation.runOnMainSync { AapService.instance?.stopForUserExit() }
            settings.connectionModes = modes
            settings.projectionPlatform = platform
        }
    }

    @Test fun dashboardBackStopsTheReceiver() = checkExit { screen ->
        screen.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    @Test fun sleepReleasesTheReceiverWithoutClosingTheTask() = checkExit { screen ->
        screen.onActivity {
            requireNotNull(AapService.instance).stopForScreenLock()
        }
        awaitService(false)
        screen.onActivity {
            assertFalse(it.isFinishing)
            assertFalse(it.isDestroyed)
            assertEquals(Lifecycle.State.RESUMED, it.lifecycle.currentState)
        }
    }

    @Test fun removingTheTaskStopsInsteadOfRestartingTheReceiver() = checkExit { screen ->
        screen.onActivity { activity ->
            val manager = activity.getSystemService(ActivityManager::class.java)
            @Suppress("DEPRECATION")
            val task = manager.appTasks.first { it.taskInfo.id == activity.taskId }
            task.finishAndRemoveTask()
        }
    }
}
