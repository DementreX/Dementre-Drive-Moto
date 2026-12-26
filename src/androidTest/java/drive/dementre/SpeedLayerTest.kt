package drive.dementre

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.min
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SpeedLayerTest {
    private fun awaitFrame(read: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (read()) return
            SystemClock.sleep(120)
        }
        fail("No matching video overlay frame")
    }

    @Test fun realSurfaceDoublesOnlyTheDialsAndDropsThemOnSceneChange() {
        ActivityScenario.launch(Dashboard::class.java).use { screen ->
            lateinit var video: SurfaceView
            lateinit var layer: CarPlaySpeedLayer
            lateinit var gps: View
            screen.onActivity { activity ->
                val container = FrameLayout(activity)
                video = SurfaceView(activity)
                gps = android.widget.TextView(activity).apply { text = "GPS" }
                layer = CarPlaySpeedLayer(activity, video, { video.width to video.height }, true, gps = gps)
                container.addView(video)
                container.addView(layer)
                activity.setContentView(container)
            }
            awaitFrame {
                var ready = false
                screen.onActivity { ready = video.width > 0 && video.holder.surface.isValid && gps.parent == null }
                ready
            }
            var scale = 1f
            screen.onActivity {
                scale = min(video.width, video.height) / 576f
                val canvas = requireNotNull(video.holder.lockCanvas())
                try {
                    canvas.drawColor(Color.rgb(65, 92, 82))
                    canvas.scale(scale, scale)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textAlign = Paint.Align.CENTER
                        textSize = 27f
                        isFakeBoldText = true
                    }
                    canvas.drawCircle(40f, 43f, 30f, paint)
                    paint.color = Color.WHITE
                    canvas.drawText("0", 40f, 52f, paint)
                    paint.color = Color.rgb(246, 117, 118)
                    canvas.drawCircle(88f, 43f, 29f, paint)
                    paint.color = Color.WHITE
                    canvas.drawCircle(88f, 43f, 22f, paint)
                    paint.color = Color.BLACK
                    canvas.drawText("20", 88f, 52f, paint)
                } finally {
                    video.holder.unlockCanvasAndPost(canvas)
                }
            }
            val bitmap = Bitmap.createBitmap((260 * scale).roundToInt(), (160 * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            fun readLayer(): Boolean {
                bitmap.eraseColor(Color.TRANSPARENT)
                screen.onActivity { layer.draw(Canvas(bitmap)) }
                return Color.alpha(bitmap.getPixel((60 * scale).roundToInt(), (64 * scale).roundToInt())) != 0
            }
            awaitFrame {
                var placed = false
                screen.onActivity { placed = gps.parent === layer && gps.width > 0 }
                placed && readLayer()
            }
            var minX = bitmap.width
            var maxX = -1
            for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) {
                val c = bitmap.getPixel(x, y)
                if (Color.red(c) > 180 && Color.green(c) < 160) {
                    minX = minOf(minX, x)
                    maxX = maxOf(maxX, x)
                }
            }
            assertEquals(116f, (maxX - minX + 1) / scale, 6f)
            assertEquals(0, Color.alpha(bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)))
            screen.onActivity {
                assertTrue(gps.x > layer.width / 2)
                val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 60 * scale, 64 * scale, 0)
                try { assertFalse(layer.dispatchTouchEvent(event)) } finally { event.recycle() }
                val plain = requireNotNull(video.holder.lockCanvas())
                try { plain.drawColor(Color.DKGRAY) } finally { video.holder.unlockCanvasAndPost(plain) }
            }
            awaitFrame { !readLayer() }
            screen.onActivity { assertNull(gps.parent) }
        }
    }
    @Test fun fittedDiallerRemapsTouchesAndNeverShowsGpsOutsideTheMap() {
        ActivityScenario.launch(Dashboard::class.java).use { screen ->
            lateinit var video: SurfaceView
            lateinit var layer: CarPlaySpeedLayer
            lateinit var gps: View
            val touches = mutableListOf<Triple<Double, Double, Boolean>>()
            screen.onActivity { activity ->
                val container = FrameLayout(activity)
                video = SurfaceView(activity)
                video.holder.setFixedSize(576, 1280)
                gps = View(activity)
                layer = CarPlaySpeedLayer(activity, video, { 576 to 1280 }, zoom = false, largeKeys = true, gps = gps) { x, y, down ->
                    touches.add(Triple(x, y, down))
                }
                container.addView(video, FrameLayout.LayoutParams(288, 640, android.view.Gravity.CENTER))
                container.addView(layer)
                activity.setContentView(container)
            }
            awaitFrame {
                var ready = false
                screen.onActivity { ready = video.width == 288 && video.holder.surface.isValid && video.holder.surfaceFrame.width() == 576 }
                ready
            }
            fun show(draw: (Canvas) -> Unit) = screen.onActivity {
                val canvas = requireNotNull(video.holder.lockCanvas())
                try {
                    canvas.drawColor(Color.rgb(32, 32, 32))
                    draw(canvas)
                } finally {
                    video.holder.unlockCanvasAndPost(canvas)
                }
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 29f }
            // The navigation cue must also attach the badge with the independent sign zoom off.
            show { canvas ->
                canvas.drawColor(Color.rgb(65, 92, 82))
                paint.color = Color.BLACK
                canvas.drawCircle(40f, 43f, 30f, paint)
                paint.color = Color.WHITE
                canvas.drawText("0", 40f, 52f, paint)
                paint.color = Color.rgb(246, 117, 118)
                canvas.drawCircle(88f, 43f, 29f, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(88f, 43f, 22f, paint)
                paint.color = Color.BLACK
                canvas.drawText("20", 88f, 52f, paint)
            }
            awaitFrame {
                var attached = false
                screen.onActivity { attached = gps.parent === layer }
                attached
            }
            show { canvas ->
                for ((i, y) in listOf(522f, 599f, 676f, 754f).withIndex()) {
                    for ((j, x) in listOf(207f, 289f, 372f).withIndex()) {
                        val selected = i == 0 && j == 0
                        paint.color = if (selected) Color.WHITE else Color.rgb(48, 48, 48)
                        canvas.drawOval(x - 32, y - 34, x + 32, y + 34, paint)
                        paint.color = if (selected) Color.BLACK else Color.WHITE
                        canvas.drawText("123456789*0#"[3 * i + j].toString(), x, y + 8, paint)
                    }
                }
                paint.color = Color.rgb(54, 211, 93)
                canvas.drawOval(256f, 814f, 320f, 882f, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(288f, 848f, 11f, paint)
            }
            val output = Bitmap.createBitmap(288, 640, Bitmap.Config.ARGB_8888)
            fun hasKeys(): Boolean {
                var visible = false
                screen.onActivity {
                    output.eraseColor(Color.TRANSPARENT)
                    val canvas = Canvas(output)
                    canvas.translate(-video.x, -video.y)
                    layer.draw(canvas)
                    visible = Color.green(output.getPixel(128, 552)) > 150 && Color.alpha(output.getPixel(144, 617)) == 0
                }
                return visible
            }
            awaitFrame { hasKeys() }
            screen.onActivity {
                assertNull(gps.parent)
                fun send(action: Int, x: Float, y: Float, expected: Boolean) {
                    val event = MotionEvent.obtain(0, 0, action, video.x + x / 2, video.y + y / 2, 0)
                    try { assertEquals(expected, layer.dispatchTouchEvent(event)) } finally { event.recycle() }
                }
                // Outside the old keypad. Its displayed upper-left key maps back to 1.
                send(MotionEvent.ACTION_DOWN, 151f, 547f, true)
                send(MotionEvent.ACTION_UP, 151f, 547f, true)
                send(MotionEvent.ACTION_DOWN, 288f, 1100f, true)
                send(MotionEvent.ACTION_UP, 288f, 1100f, true)
                assertEquals(listOf(true, false, true, false), touches.map { it.third })
                assertEquals(207.0, touches[0].first, 6.0)
                assertEquals(522.0, touches[0].second, 6.0)
                assertEquals(848.0, touches[2].second, 6.0)
                send(MotionEvent.ACTION_DOWN, 288f, 1100f, true)
                send(MotionEvent.ACTION_CANCEL, 288f, 1100f, true)
                assertFalse(touches.last().third)
                assertTrue(touches.last().second < 500)
                send(MotionEvent.ACTION_DOWN, 43f, 1235f, false)
                assertEquals(6, touches.size)
            }
            show { }
            awaitFrame { !hasKeys() }
            screen.onActivity { assertNull(gps.parent) }
        }
    }
}
