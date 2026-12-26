package drive.dementre

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import com.andrerinas.openheadunit.main.SettingsActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectionIntegrationTest {
    @get:Rule val panel = createAndroidComposeRule<Dashboard>()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun onlyDashboardLaunchesAndAllProjectionComponentsAreLocal() {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        assertEquals(listOf(Dashboard::class.java.name), pm.queryIntentActivities(launcher, 0).map { it.activityInfo.name })
        val name = "Телефон & Moto"
        val named = receiverLink(context, "connect", "device_name", name)
        assertEquals(name, named.data?.getQueryParameter("device_name"))
        for (intent in listOf(receiverLink(context, "connect"), named, receiverLink(context, "disconnect"),
            receiverSettings(context, true), CarPlayNativeActivity.intent(context))) {
            val info = pm.getActivityInfo(requireNotNull(intent.component), 0)
            assertEquals(context.packageName, info.packageName)
            assertFalse(info.exported)
        }
        assertFalse(pm.getServiceInfo(ComponentName(context, AapService::class.java), 0).exported)
        assertFalse(currentProjection(context).live)
    }

    @Test fun displayStaysOnDuringSetupAndNoIdentityCannotStartCarPlay() {
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        panel.runOnIdle { assertTrue(panel.activity.window.attributes.flags and keepOn != 0) }
        panel.onNodeWithText("CarPlay").performScrollTo().performClick()
        panel.onNodeWithText("Настроить CarPlay").performScrollTo().assertIsDisplayed()
        assertTrue(connectCarPlay(context, false).contains("MFi"))
        assertTrue(connectCarPlay(context, true).contains("MFi"))
        panel.onNodeWithText("Android Auto").performScrollTo().performClick()
        panel.onNodeWithText("Подключить Android Auto").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("CarPlay").performScrollTo().performClick()
    }

    @Test fun embeddedCarPlaySettingsKeepTheScreenOn() {
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        ActivityScenario.launch<SettingsActivity>(receiverSettings(context, true)).use { screen ->
            screen.onActivity { assertTrue(it.window.attributes.flags and keepOn != 0) }
        }
    }
}
