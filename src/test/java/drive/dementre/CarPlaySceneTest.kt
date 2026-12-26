package drive.dementre

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class CarPlaySceneTest {
    private val width = 576
    private val height = 1280
    private val xs = listOf(207, 289, 372)
    private val ys = listOf(522, 599, 676, 754)

    private fun dialler(w: Int = width, missing: Int = -1, call: Boolean = true, invert: Int = 0): CarPlayScene {
        val scale = w.toFloat() / width
        val h = (height * scale).roundToInt()
        val p = IntArray(w * h) { 0x202020 }
        fun disc(x: Int, y: Int, fill: Int, ink: Int) {
            for (j in -35..35) for (i in -33..33) {
                if ((i / 32.0).pow(2) + (j / 34.0).pow(2) > 1) continue
                val dx = ((x + i) * scale).toInt()
                val dy = ((y + j) * scale).toInt()
                p[dy * w + dx] = if (abs(i) < 6 && abs(j) < 13) ink else fill
            }
        }
        ys.forEachIndexed { row, y -> xs.forEachIndexed { column, x ->
            val key = row * 3 + column
            if (key != missing) {
                if (key == invert) disc(x, y, 0xeeeeee, 0x111111) else disc(x, y, 0x303030, 0xffffff)
            }
        } }
        if (call) disc(288, 848, 0x39d75a, 0xffffff)
        return CarPlayScene(p, w, h)
    }

    @Test fun allButtonsGrowWithAccurateInverseIncludingEdgesAndCall() {
        for (w in listOf(288, 432, 576)) {
            val scale = w.toFloat() / width
            val pad = requireNotNull(dialler(w).keypad())
            assertTrue(pad.scale in 1.6f..1.8f)
            assertTrue(pad.expandedBottom < 1195 * scale)
            assertTrue(pad.top > 460 * scale)
            assertTrue(pad.expandedLeft > 0 && pad.expandedRight < w)
            assertFalse(pad.contains(288 * scale, 1230 * scale))
            for ((x,y) in ys.flatMap { y -> xs.map { x -> x to y } } + (288 to 848)) {
                for (offset in listOf(-28, 0, 28)) {
                    val sx = (x + offset) * scale
                    val sy = y * scale
                    val px = pad.expandedLeft + (sx - pad.left) * pad.scale
                    val py = pad.top + (sy - pad.top) * pad.scale
                    assertTrue(pad.contains(px, py))
                    assertEquals(sx, pad.sourceX(px), .001f)
                    assertEquals(sy, pad.sourceY(py), .001f)
                }
            }
        }
    }

    @Test fun pressedKeysStayEnlargedAndIncompleteGridsStayNative() {
        for (i in 0..11) {
            assertNotNull("selected key $i", dialler(invert = i).keypad())
            assertNull("missing key $i", dialler(missing = i).keypad())
        }
        assertNull(dialler(call = false).keypad())
        assertFalse(dialler().hasMapPointer())
    }

    @Test fun navigatorPointerWithNoSpeedLimitAndNoFalsePositiveOnPlainScreen() {
        val p = IntArray(width * height) { 0x344c61 }
        val scene = CarPlayScene(p, width, height)
        assertFalse(scene.hasMapPointer())
        for (dy in 0..74) for (dx in -dy * 3 / 8..dy * 3 / 8) {
            p[(752 + dy) * width + 288 + dx] = if (dy in 33..51) 0xf6f6f6 else 0xef1917
        }
        assertTrue(scene.hasMapPointer())
        assertNull(scene.keypad())
        p.fill(0x202020)
        assertFalse(scene.hasMapPointer())
        assertNull(scene.keypad())
    }
}
