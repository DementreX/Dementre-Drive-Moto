package drive.dementre

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.InputAction
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import drive.receiver.CarPlayMediaControls
import drive.receiver.CarPlayMediaControls.Link
import org.junit.Assert.*
import org.junit.Test

class CarPlayMediaControlsTest {
    private val reports = mutableListOf<Int>()
    private var link: Link? = Link(true, 1) { uid, bytes ->
        assertEquals(0x2a2a2a2cL, uid)
        reports.add(bytes.single().toInt())
    }
    private val controls = CarPlayMediaControls({ link })

    @Test fun onePressAndOneNeutralReportOnBothTransports() {
        for (wireless in listOf(true, false)) {
            link = link!!.copy(wireless = wireless)
            reports.clear()
            listOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_STOP,
                KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD).forEach {
                assertTrue(controls.click(it))
            }
            assertEquals(listOf(1,0, 2,0, 3,0, 4,0, 5,0, 2,0, 4,0, 5,0), reports)
        }
        assertTrue(controls.status.value!!.accepted)
    }

    @Test fun aClosedChannelDoesNotReplayOrFallBackToAndroid() {
        val old = link
        link = Link(true, 2) { _, _ -> false }
        assertTrue(controls.click(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertFalse(controls.status.value!!.accepted)
        link = Link(false, 3) { _, _ -> link = old; true }
        assertTrue(controls.click(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertFalse(controls.status.value!!.accepted)
        assertTrue(reports.isEmpty())
        link = null
        assertFalse(controls.click(KeyEvent.KEYCODE_MEDIA_NEXT))
    }

    @Test fun automaticRoutingDistinguishesAHelmetOutputFromACompetingPlayer() {
        var local = true
        val auto = CarPlayMediaControls({ link }, mode = { MediaKeyRoutingPolicy.Mode.AUTO },
            audioOnReceiver = { local }, competingLink = { true })
        assertTrue(auto.click(KeyEvent.KEYCODE_MEDIA_NEXT))
        local = false
        assertFalse(auto.click(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(listOf(4, 0), reports)
    }

    @Test fun disabledIgnoredLearningVolumeAndCallsAreLeftAlone() {
        val next = KeyEvent.KEYCODE_MEDIA_NEXT
        val blocked = CarPlayMediaControls({ link }, mode = { MediaKeyRoutingPolicy.Mode.NEVER })
        val ignored = CarPlayMediaControls({ link }, bindings = { mapOf(next to InputAction.Ignore) })
        val learning = CarPlayMediaControls({ link }, learning = { true })
        assertFalse(blocked.click(next))
        assertFalse(ignored.click(next))
        assertFalse(learning.click(next))
        assertFalse(controls.click(KeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(controls.click(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertFalse(controls.click(KeyEvent.KEYCODE_CALL))
        assertFalse(controls.click(KeyEvent.KEYCODE_ENDCALL))
        assertTrue(reports.isEmpty())
    }
}
