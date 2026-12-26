package drive.dementre

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SpeedSignsTest {
    private val detector = SpeedSignDetector()

    // Same proportions as the 576 x 1280 portrait view. Draw only the two dials on a plain map.
    private fun corner(w: Int = 288, speed: Boolean = true, rim: Boolean = true,
                       digits: Boolean = true, warning: Boolean = false): IntArray {
        val scale = w / 288f
        return IntArray(w * (w / 2)) { index ->
            val x = (index % w + .5f) / scale
            val y = (index / w + .5f) / scale
            val d = hypot(x - 88, y - 43)
            when {
                digits && d < 22 && abs(y - 43) < 10 && abs(abs(x - 88) - 6) < 3 -> 0x121212
                d < 22 -> 0xf8f8f8
                d < 29 && rim -> 0xf67576
                speed && abs(hypot(x - 40, (y - 43) * .75f) - 6) < 1.8 -> 0xffffff
                speed && hypot(x - 40, y - 43) <= 30 -> if (warning) 0xd82710 else 0x070709
                else -> 0x3e615b
            }
        }
    }

    @Test fun findsBothDialsAcrossResolutionsAndWarningColours() {
        for (w in listOf(160, 288, 384, 512)) for (warning in listOf(false, true)) {
            val signs = requireNotNull(detector.find(corner(w, warning = warning), w, w / 2))
            val scale = w / 288f
            assertEquals(40f * scale, signs.speedX, 2f)
            assertEquals(88f * scale, signs.limitX, 2f)
            assertEquals(43f * scale, signs.y, 2f)
            assertEquals(29f * scale, signs.radius, 1.5f)
        }
    }

    @Test fun noStalePairForPlainMapSingleSignOrEmptyCircles() {
        assertNotNull(detector.find(corner(), 288, 144))
        for (frame in listOf(corner(speed = false), corner(rim = false), corner(digits = false),
            IntArray(288 * 144), IntArray(288 * 144) { 0xffffffff.toInt() })) {
            assertNull(detector.find(frame, 288, 144))
        }
    }

    @Test fun doublesDisplayedSizeAccountingForLetterboxAndVideoScaling() {
        val signs = SpeedSigns(40f, 88f, 43f, 29f)
        val area = signs.zoom(20f, 110f, 1.5f, 1.25f)
        assertEquals(2 * 106 * 1.5f, area.right - area.left, .01f)
        assertEquals(2 * 58 * 1.25f, area.bottom - area.top, .01f)
        assertTrue(area.left >= 20f && area.top >= 110f)
        assertTrue(area.left <= 20f + signs.left * 1.5f)
        assertTrue(area.top <= 110f + signs.top * 1.25f)
    }
}
