package drive.dementre

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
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
            OpenHeadunitCarPlay.settings(context), CarPlayNativeActivity.intent(context))) {
            val info = pm.getActivityInfo(requireNotNull(intent.component), 0)
            assertEquals(context.packageName, info.packageName)
            assertFalse(info.exported)
        }
        assertFalse(pm.getServiceInfo(ComponentName(context, AapService::class.java), 0).exported)
        assertFalse(OpenHeadunitCarPlay.session(emptyList()).live)
    }

    @Test fun displayStaysOnDuringSetupAndNoIdentityCannotStartCarPlay() {
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        panel.runOnIdle { assertTrue(panel.activity.window.attributes.flags and keepOn != 0) }
        panel.onNodeWithText("Спидометр GPS").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("Яндекс ×2").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("CarPlay").performScrollTo().performClick()
        panel.onNodeWithText("Настроить CarPlay").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("Wi-Fi").performScrollTo().performClick()
        panel.onNodeWithText("Bluetooth этого Android").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("Для CarPlay нужна Apple MFi Identity").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("Ожидание iPhone").assertDoesNotExist()
        panel.onNodeWithText("Включить CarPlay по Wi-Fi").assertDoesNotExist()
        panel.onNodeWithText("Сделать Android видимым").assertDoesNotExist()
        panel.onNodeWithText("USB").performScrollTo().performClick()
        panel.onNodeWithText("Bluetooth этого Android").assertDoesNotExist()
        panel.onNodeWithText("Подключить iPhone по USB").assertDoesNotExist()
        assertNull(OpenHeadunitCarPlay.discoveryRequest())
        assertTrue(OpenHeadunitCarPlay.connect(context, false).contains("MFi"))
        assertTrue(OpenHeadunitCarPlay.connect(context, true).contains("MFi"))
        panel.onNodeWithText("Android Auto").performScrollTo().performClick()
        panel.onNodeWithText("Подключить Android Auto").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("CarPlay").performScrollTo().performClick()
    }

    @Test @SdkSuppress(minSdkVersion = 28)
    fun gpsAndYandexSwitchesAreIndependentAndSurviveRecreation() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
        automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        val prefs = context.getSharedPreferences("dashboard", Context.MODE_PRIVATE)
        val old = prefs.all
        try {
            prefs.edit().remove(SPEED_ENABLED).remove(YANDEX_ZOOM).remove(LARGE_KEYS).apply()
            panel.activityRule.scenario.recreate()
            val gps = panel.onNodeWithText("Спидометр GPS")
            val zoom = panel.onNodeWithText("Яндекс ×2")
            val keys = panel.onNodeWithText("Крупные кнопки набора")
            keys.assertIsOn().performClick()
            keys.assertIsOff()
            gps.assertIsOn().performClick()
            gps.assertIsOff()
            panel.onNodeWithText("км/ч").assertDoesNotExist()
            zoom.assertIsOn()
            panel.activityRule.scenario.recreate()
            gps.assertIsOff()
            keys.assertIsOff().performClick()
            zoom.assertIsOn().performClick()
            zoom.assertIsOff()
            gps.performClick().assertIsOn()
            panel.onNodeWithText("км/ч").assertDoesNotExist()
            panel.activityRule.scenario.recreate()
            gps.assertIsOn()
            keys.assertIsOn()
            zoom.assertIsOff()
            zoom.performClick().assertIsOn()
            panel.onNodeWithText("км/ч").assertDoesNotExist()
        } finally {
            val edit = prefs.edit()
            for (key in listOf(SPEED_ENABLED, YANDEX_ZOOM, LARGE_KEYS)) {
                if (key in old) edit.putBoolean(key, old[key] as Boolean) else edit.remove(key)
            }
            edit.apply()
        }
    }

    @Test fun embeddedCarPlaySettingsKeepTheScreenOn() {
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        ActivityScenario.launch<SettingsActivity>(OpenHeadunitCarPlay.settings(context)).use { screen ->
            screen.onActivity { assertTrue(it.window.attributes.flags and keepOn != 0) }
        }
    }
}
