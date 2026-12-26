package drive.dementre

import kotlin.math.*

/** Source and destination are in the same sampled video coordinates, before display fitting. */
internal data class DialPad(val left: Int, val top: Int, val right: Int, val bottom: Int, val scale: Float) {
    val expandedLeft = (left + right - (right - left) * scale) / 2f
    val expandedRight = expandedLeft + (right - left) * scale
    val expandedBottom = top + (bottom - top) * scale
    fun contains(x: Float, y: Float) = x >= expandedLeft && x < expandedRight && y >= top && y < expandedBottom
    fun sourceX(x: Float) = left + (x - expandedLeft) / scale
    fun sourceY(y: Float) = top + (y - top) / scale
}

/** No text or numbers are read. Only accept the portrait keypad after checking all twelve keys. */
internal class CarPlayScene(private val p: IntArray, private val w: Int, private val h: Int) {
    private fun pixel(x: Int, y: Int) = if (x in 0 until w && y in 0 until h) p[y * w + x] else 0
    private fun red(c: Int) = c ushr 16 and 255
    private fun green(c: Int) = c ushr 8 and 255
    private fun blue(c: Int) = c and 255
    private fun light(x: Int, y: Int): Int {
        val c = pixel(x, y)
        return (red(c) + green(c) * 2 + blue(c)) / 4
    }

    fun keypad(): DialPad? {
        if (w < 160 || h < w * 1.35f) return null
        // Look for a single green disc near the centre, away from the dock and status icons.
        var left = w
        var right = 0
        var top = h
        var bottom = 0
        var count = 0
        for (y in h * 55 / 100 until h * 83 / 100) for (x in w * 37 / 100 until w * 63 / 100) {
            val c = p[y * w + x]
            if (green(c) < 144 || green(c) - red(c) < 64 || green(c) - blue(c) < 42) continue
            left = min(left, x)
            right = max(right, x)
            top = min(top, y)
            bottom = max(bottom, y)
            count++
        }
        val d = right - left + 1
        val height = bottom - top + 1
        if (d !in w / 16..w / 5 || abs(height - d) > d * .2f ||
            count !in (d * height * .48f).toInt()..(d * height * .86f).toInt()) return null
        val cx = (left + right) / 2
        val cy = (top + bottom) / 2
        if (abs(cx - w / 2) > d * .35f) return null
        val bg = light(cx - d * 2, cy)
        if (bg > 115) return null

        // Walk up the centre column. The valley between keys follows the background even
        // when a selected key has inverted colours. Measure row spacing instead of fixing a DPI.
        fun face(x: Int, y: Int) = light(x, y) >= bg + 9
        // A pressed key has black ink, and compression adds bright pixels to dark gaps.
        // A vote across the face is stable in both cases.
        fun onCentreKey(y: Int): Boolean {
            var lit = 0
            for (i in -4..4) if (face(cx + d * i / 12, y)) lit++
            return lit >= 4
        }
        fun columnFace(x: Int, y: Int): Boolean {
            var lit = 0
            for (i in -3..3) if (face(x, y + height * i / 12)) lit++
            return lit >= 4
        }
        val rows = IntArray(4)
        var y = top - height / 5
        for (i in rows.indices) {
            val start = y
            while (y > 0 && !(onCentreKey(y) && onCentreKey(y - 1)) && start - y <= height) y--
            val end = y
            while (y > 0 && (onCentreKey(y) || onCentreKey(y - 1)) && end - y <= height * 1.3f) y--
            if (end - y !in (height * .74f).toInt()..(height * 1.23f).toInt()) return null
            rows[i] = (end + y + 1) / 2
            val step = if (i == 0) cy - rows[i] else rows[i - 1] - rows[i]
            if (step < height * .97f || step > height * (if (i == 0) 1.8f else 1.45f)) return null
        }
        if (rows.last() < h * .19f) return null
        val pitch = (rows.first() - rows.last()) / 3f
        if ((1..3).any { abs(rows[it - 1] - rows[it] - pitch) > height * .1f }) return null
        for (row in rows) for (column in -1..1) {
            val x = cx + (column * d * 1.29f).roundToInt()
            // Require a key face surrounding a contrasting glyph, separated by dark gutters.
            if (!columnFace(x - d / 4, row) || !columnFace(x + d / 4, row) ||
                columnFace(x + d * 63 / 100, row)) return null
            var lo = 255
            var hi = 0
            val step = max(1, d / 22)
            for (j in -height / 3..height / 3 step step) for (i in -d / 3..d / 3 step step) {
                val value = light(x + i, row + j)
                lo = min(lo, value)
                hi = max(hi, value)
            }
            if (hi - lo < 75) return null
        }
        val halfWidth = (d * 1.96f).roundToInt()
        val first = rows.last() - (height * .56f).roundToInt()
        val last = bottom + height / 12 + 1
        // Grow down from the first row. Keep the entered number above and the dock below untouched.
        val scale = minOf(2f, (min(cx, w - cx) - w * .025f) / halfWidth, (h * .91f - first) / (last - first))
        if (scale < 1.15f) return null
        return DialPad(cx - halfWidth, first, cx + halfWidth, last, scale)
    }

    /** Secondary evidence when the navigator omits the limit disc. The red/white pointer
     * widens towards its base and is above the dock, with coloured map pixels on both sides. */
    fun hasMapPointer(): Boolean {
        val side = min(w, h)
        fun isRed(x: Int, y: Int): Boolean {
            val c = pixel(x, y)
            return red(c) > 160 && red(c) - green(c) > 85 && red(c) - blue(c) > 65
        }
        fun white(x: Int, y: Int): Boolean {
            val c = pixel(x, y)
            return minOf(red(c), green(c), blue(c)) > 188
        }
        fun coloured(x: Int, y: Int): Boolean {
            val c = pixel(x, y)
            return maxOf(red(c), green(c), blue(c)) - minOf(red(c), green(c), blue(c)) > 12
        }
        val step = max(1, side / 190)
        for (y in h / 3 until h * 83 / 100 step step) for (x in w / 3 until w * 2 / 3 step step) {
            if (!isRed(x, y) || isRed(x, y - step)) continue
            for (r in side / 32..side / 14 step step) {
                if (!isRed(x, y + r / 2) || !white(x, y + r * 3 / 2)) continue
                if (isRed(x - r / 2, y + r / 2) || isRed(x + r / 2, y + r / 2)) continue
                if (white(x - r / 3, y + r * 3 / 2) && white(x + r / 3, y + r * 3 / 2) &&
                    isRed(x - r / 2, y + r * 9 / 4) && isRed(x + r / 2, y + r * 9 / 4) &&
                    coloured(x - r * 2, y + r) && coloured(x + r * 2, y + r)) return true
            }
        }
        return false
    }
}
