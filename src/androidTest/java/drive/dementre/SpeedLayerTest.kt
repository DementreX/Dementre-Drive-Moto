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
                gps = View(activity)
                layer = CarPlaySpeedLayer(activity, video, { video.width to video.height }, true)
                layer.addView(gps, FrameLayout.LayoutParams(100, 50))
                container.addView(video)
                container.addView(layer)
                activity.setContentView(container)
            }
            awaitFrame {
                var ready = false
                screen.onActivity { ready = video.width > 0 && video.holder.surface.isValid && gps.width > 0 }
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
            awaitFrame { readLayer() }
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
        }
    }
}
