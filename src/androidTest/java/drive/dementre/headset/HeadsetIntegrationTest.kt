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

    @Test fun profileUsesOnlyReceiverAudioSettings() {
        val phone = headsetSettings(HeadsetPairing.Phone).getJSONObject("settings")
        assertEquals(2, phone.length())
        assertFalse(phone.getBoolean("enable-audio-sink"))
        assertFalse(phone.getBoolean("use-head-unit-microphone"))
        val display = headsetSettings(HeadsetPairing.Display).getJSONObject("settings")
        assertEquals(4, display.getInt("mic-input-source"))
        assertTrue(display.getBoolean("enable-audio-sink"))
        assertEquals(AudioManager.STREAM_MUSIC, display.getInt("media-audio-stream"))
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
