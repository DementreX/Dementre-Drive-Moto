package drive.dementre.headset

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeOptions
import com.andrerinas.openheadunit.utils.SystemOptimizer
import drive.dementre.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class HeadsetIntegrationTest {
    @get:Rule val panel = createAndroidComposeRule<Dashboard>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    @Test fun panelWorksWithoutMicrophoneOrNearbyDevicePermission() {
        val device = UiDevice.getInstance(instrumentation)
        panel.onNodeWithText("Bluetooth-гарнитуры").performScrollTo().performClick()
        panel.onNodeWithText("Голосовая связь").performScrollTo().assertIsDisplayed()
        panel.onNodeWithText("Включить звонки CarPlay").performScrollTo().assertIsNotEnabled()
        assertFalse(CarPlayVoice.enabled(context))
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT))
        }
        val handler = device.executeShellCommand(
            "cmd package resolve-activity --brief -a android.settings.BLUETOOTH_SETTINGS"
        ).trim().lineSequence().last().substringBefore('/')
        panel.onNodeWithText("Настройки Bluetooth").performScrollTo().performClick()
        assertTrue("Expected Bluetooth settings package $handler; foreground: " + device.currentPackageName,
            device.wait(Until.hasObject(By.pkg(handler)), 15000))
        device.pressBack()
    }

    @Test fun helmetProfileUsesEmbeddedReceiverAudioTracks() {
        val settings = com.andrerinas.openheadunit.App.provide(context).settings
        applyHeadsetSettings(settings, false)
        assertFalse(settings.enableAudioSink)
        assertFalse(settings.useHeadUnitMicrophone)
        val native = CarPlayNativeOptions.fromSettings(settings, false, SystemOptimizer.DisplaySizePreset.values().first())
        assertFalse("Android Auto must not silence CarPlay", native.disableAudioOutput)
        assertFalse("CarPlay must preserve the Android Auto preference", settings.enableAudioSink)
        applyHeadsetSettings(settings)
        assertEquals(4, settings.micInputSource)
        assertTrue(settings.enableAudioSink)
        assertFalse(settings.separateAudioStreams)
        assertFalse(settings.useAAudioOutput)
        assertEquals(AudioManager.STREAM_MUSIC, settings.mediaAudioStream)
    }

    @Test fun disconnectedDeviceNeverFallsBackToBuiltInAudio() = runBlocking {
        val audio = context.getSystemService(AudioManager::class.java)
        val mode = audio.mode
        val gone = HeadsetPort(-1, "Disconnected", Profile.Stereo, null)
        try {
            checkOutput(audio, gone)
            fail("Missing route accepted")
        } catch (_: IOException) { }
        try {
            checkMicrophone(audio, gone.copy(profile = Profile.HandsFree))
            fail("Missing microphone accepted")
        } catch (_: IOException) { }
        assertEquals(mode, audio.mode)
        assertNull(bluetoothProfile(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertNull(bluetoothProfile(AudioDeviceInfo.TYPE_BUILTIN_MIC))
    }
}
