package drive.dementre.headset

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import drive.dementre.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class HeadsetIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    @Test fun panelWorksWithoutMicrophoneOrNearbyDevicePermission() {
        context.startActivity(Intent(context, Dashboard::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val device = UiDevice.getInstance(instrumentation)
        fun find(text: String): UiObject {
            val selector = UiSelector().text(text)
            UiScrollable(UiSelector().scrollable(true)).scrollIntoView(selector)
            return device.findObject(selector)
        }
        assertTrue(find("Bluetooth-гарнитуры").click())
        assertTrue(find("Настройки Bluetooth").exists())
        assertTrue(find("Голосовая связь").exists())
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        assertTrue(find("Настройки Bluetooth").click())
        assertTrue(device.wait(Until.hasObject(By.pkg("com.android.settings").depth(0)), 10000))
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
