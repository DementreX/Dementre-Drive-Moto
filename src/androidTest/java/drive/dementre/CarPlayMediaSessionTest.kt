package drive.dementre

import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import android.support.v4.media.session.MediaSessionCompat
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import drive.receiver.CarPlayMediaCallback
import drive.receiver.CarPlayMediaControls
import drive.receiver.CarPlayMediaControls.Link
import drive.receiver.CarPlayPhone
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class CarPlayMediaSessionTest {
    @Test fun headsetHookAnswersAndEndsOnlyTheCurrentCall() {
        val reports = mutableListOf<Pair<Long, Int>>()
        val link = Link(true, 1) { uid, bytes -> reports.add(uid to bytes.single().toInt()) }
        var call: CarPlayPhone.Call? = CarPlayPhone.Call(100, false)
        val controls = CarPlayMediaControls({ link }, call = { call })
        fun press() {
            val key = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK)
            assertTrue(controls.button(key, fromSession = true))
            assertTrue(controls.button(KeyEvent.changeAction(key, KeyEvent.ACTION_UP), fromSession = true))
        }
        val incoming = requireNotNull(call)
        press()
        call = incoming.copy(active = true)
        SystemClock.sleep(480)
        assertFalse(controls.phoneButton(incoming, KeyEvent.KEYCODE_CALL))
        press()
        call = null
        press()
        val tel = 0x2a2a2a2dL
        val media = tel - 1
        assertEquals(listOf(tel to 1, tel to 0, tel to 3, tel to 0, media to 3, media to 0), reports)
    }

    @Test fun androidTransportAndMediaButtonsReachOnlyTheCurrentCarPlaySession() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val reports = LinkedBlockingQueue<Int>()
        val fallback = LinkedBlockingQueue<Int>()
        fun report(uid: Long, bytes: ByteArray): Boolean =
            uid == 0x2a2a2a2cL && reports.offer(bytes.single().toInt())
        var link: Link? = Link(true, 0, ::report)
        val controls = CarPlayMediaControls({ link })
        lateinit var session: MediaSessionCompat
        fun sync() = controls.sync(scope) { controls.publish(session, it) }
        fun expect(usage: Int) {
            assertEquals(usage, reports.poll(4, TimeUnit.SECONDS))
            assertEquals(0, reports.poll(4, TimeUnit.SECONDS))
        }
        try {
            instrumentation.runOnMainSync {
                session = MediaSessionCompat(context, "DriveCarPlayTest")
                session.setCallback(CarPlayMediaCallback(controls) { fallback.offer(it) })
                sync()
                controls.noteAudio()
            }
            val controller = MediaController(context, session.sessionToken.token as MediaSession.Token)
            val until = SystemClock.uptimeMillis() + 4000
            while (controller.playbackState?.state != PlaybackState.STATE_PLAYING && SystemClock.uptimeMillis() < until) {
                SystemClock.sleep(50)
            }
            assertEquals(PlaybackState.STATE_PLAYING, controller.playbackState?.state)
            val transport = controller.transportControls
            transport.pause()
            expect(2)
            instrumentation.waitForIdleSync()
            assertEquals(PlaybackState.STATE_PAUSED, controller.playbackState?.state)
            // Buffered audio must not undo the pause before the headset is pressed again.
            controls.noteAudio()
            SystemClock.sleep(350)
            assertEquals(PlaybackState.STATE_PAUSED, controller.playbackState?.state)
            controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            expect(1)
            transport.pause()
            expect(2)
            transport.play()
            expect(1)
            transport.skipToNext()
            expect(4)
            transport.skipToPrevious()
            expect(5)
            transport.stop()
            expect(2)

            val now = SystemClock.uptimeMillis()
            val next = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0)
            controller.dispatchMediaButtonEvent(next)
            expect(4)
            controller.dispatchMediaButtonEvent(KeyEvent.changeTimeRepeat(next, now + 1, 1))
            controller.dispatchMediaButtonEvent(KeyEvent.changeAction(next, KeyEvent.ACTION_UP))
            instrumentation.runOnMainSync { controls.button(next) }
            controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            expect(1)
            controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK))
            expect(3)
            assertTrue(fallback.isEmpty())
            instrumentation.runOnMainSync {
                link = Link(false, 1, ::report)
                sync()
                controls.button(next)
            }
            expect(4)
            instrumentation.runOnMainSync {
                link = null
                sync()
            }
            assertFalse(session.isActive)
            assertNull(controls.status.value)
            transport.play()
            assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY, fallback.poll(4, TimeUnit.SECONDS))
            assertTrue(reports.isEmpty())
        } finally {
            instrumentation.runOnMainSync {
                scope.cancel()
                session.release()
            }
        }
    }
}
