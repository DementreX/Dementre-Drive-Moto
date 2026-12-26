package drive.dementre

import kotlin.math.*

/** Positions in the sampled video corner. No OCR or reconstruction of road data. */
internal data class SpeedSigns(val speedX: Float, val limitX: Float, val y: Float, val radius: Float) {
    val left get() = speedX - radius
    val top get() = y - radius
    val width get() = limitX - speedX + 2 * radius

    fun zoom(x: Float, y: Float, scaleX: Float, scaleY: Float): ZoomBounds {
        // Grow towards the middle of the map, keeping the original pair under its enlarged copy.
        val l = x + max(0f, left - radius * 0.3f) * scaleX
        val t = y + max(0f, top - radius * 0.3f) * scaleY
        return ZoomBounds(l, t, l + width * scaleX * 2, t + radius * scaleY * 4)
    }
}

internal data class ZoomBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Finds a white speed-limit disc with a red rim and a neighbouring speed dial to its left.
 * The application menu, isolated road signs and other map pixels should remain untouched.
 * Scratch buffers are reused on one sampling thread.
 */
internal class SpeedSignDetector {
    private var visited = BooleanArray(0)
    private var queue = IntArray(0)

    private fun white(c: Int): Boolean {
        val r = c ushr 16 and 255
        val g = c ushr 8 and 255
        val b = c and 255
        return minOf(r, g, b) >= 172 && maxOf(r, g, b) - minOf(r, g, b) < 70
    }

    private fun red(c: Int): Boolean {
        val r = c ushr 16 and 255
        val g = c ushr 8 and 255
        val b = c and 255
        return r >= 148 && r - g >= 50 && r - b >= 38
    }

    private fun dark(c: Int) = (c ushr 16 and 255) < 95 && (c ushr 8 and 255) < 95 && (c and 255) < 100

    fun find(pixels: IntArray, w: Int, h: Int): SpeedSigns? {
        if (w < 40 || h < 20 || pixels.size < w * h) return null
        if (queue.size < w * h) {
            visited = BooleanArray(w * h)
            queue = IntArray(w * h)
        } else visited.fill(false)

        // Flood-fill the white interior. Digits make holes but do not change its outer diameter.
        for (start in 0 until w * h) {
            if (visited[start] || !white(pixels[start])) continue
            var head = 0
            var tail = 0
            var left = w
            var right = 0
            var top = h
            var bottom = 0
            fun add(index: Int) {
                if (!visited[index] && white(pixels[index])) {
                    visited[index] = true
                    queue[tail++] = index
                }
            }
            add(start)
            while (head < tail) {
                val index = queue[head++]
                val x = index % w
                val y = index / w
                left = min(left, x)
                right = max(right, x)
                top = min(top, y)
                bottom = max(bottom, y)
                if (x > 0) add(index - 1)
                if (x + 1 < w) add(index + 1)
                if (y > 0) add(index - w)
                if (y + 1 < h) add(index + w)
            }
            val width = right - left + 1
            val height = bottom - top + 1
            if (width < max(10, w / 20) || width > w * 0.33f || abs(width - height) > width * 0.17f) continue
            if (tail < width * height * 0.37f) continue
            val cx = (left + right + 1) / 2f
            val cy = (top + bottom + 1) / 2f
            val inner = (width + height) / 4f
            if (cx < inner * 2.8f || cy > h * 0.77f) continue
            fun sample(x: Float, y: Float): Int =
                if (x >= 0 && x < w && y >= 0 && y < h) pixels[y.toInt() * w + x.toInt()] else 0

            var rim = 0
            var totalRadius = 0f
            for (i in 0 until 24) {
                val dx = cos(i * PI / 12).toFloat()
                val dy = sin(i * PI / 12).toFloat()
                var radius = inner * 1.10f
                if (!red(sample(cx + dx * radius, cy + dy * radius))) continue
                while (radius < inner * 1.46f && red(sample(cx + dx * radius, cy + dy * radius))) radius++
                totalRadius += radius - 0.5f
                rim++
            }
            if (rim < 17) continue
            val r = totalRadius / rim
            if (cy < r - 2 || cy + r > h || cx + r > w) continue
            var ink = 0
            for (j in -5..5) for (i in -8..8) {
                if (dark(sample(cx + i * inner / 10, cy + j * inner / 10))) ink++
            }
            if (ink < 5) continue

            // The left dial slightly overlaps the sign. Check its face and contrasting numerals.
            for (spacing in SPACINGS) {
                val sx = cx - spacing * r
                if (sx < r - 2) continue
                var face = 0
                var light = 0
                var warning = 0
                for (j in -8..8) for (i in -8..8) {
                    if (i * i + j * j > 64 || i > 6) continue
                    val c = sample(sx + r * i / 10, cy + r * j / 10)
                    if (dark(c) || red(c)) face++
                    if (abs(i) <= 5 && abs(j) <= 4) {
                        if (white(c)) light++
                        if (red(c)) warning++
                    }
                }
                if (face >= 117 && (light >= 4 || warning in 5..60)) {
                    return SpeedSigns(sx, cx, cy, r)
                }
            }
        }
        return null
    }

    private companion object {
        val SPACINGS = floatArrayOf(1.65f, 1.8f, 1.5f, 2f, 2.15f)
    }
}
