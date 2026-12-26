package drive.dementre

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.*

internal const val YANDEX_ZOOM = "yandex-speed-zoom"

/** Only the video surface is sampled, so neither the GPS badge nor the zoom can feed back. */
internal class CarPlaySpeedLayer(
    context: Context,
    private val video: SurfaceView,
    private val pictureSize: () -> Pair<Int, Int>?,
    private val zoom: Boolean
) : FrameLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val gap = (8 * resources.displayMetrics.density).roundToInt()
    private val backing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(6, 11, 16) }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val origin = IntArray(2)
    private var sampler: CornerSampler? = null
    private var frame: SignFrame? = null
    private val expire = Runnable { display(null) }
    private val poll = Runnable { sample() }

    init { setWillNotDraw(false) }

    override fun dispatchTouchEvent(ev: MotionEvent) = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (zoom) {
            sampler = CornerSampler()
            main.post(poll)
        }
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(poll)
        main.removeCallbacks(expire)
        sampler?.close()
        sampler = null
        frame = null
        image.shader = null
        super.onDetachedFromWindow()
    }

    private fun sample() {
        val worker = sampler ?: return
        val size = pictureSize()
        if (!isShown || video.width == 0 || video.height == 0 || size == null ||
            min(size.first, size.second) < 160 || !video.holder.surface.isValid) {
            display(null)
            main.postDelayed(poll, 350)
            return
        }
        val started = SystemClock.uptimeMillis()
        worker.copy(video.holder.surface, size.first, size.second) { result ->
            main.post {
                if (sampler !== worker) return@post
                val age = SystemClock.uptimeMillis() - started
                display(result?.takeIf { age < 600 && pictureSize() == size && video.holder.surface.isValid })
                // At most one request in flight. Back off outside the navigator.
                main.postDelayed(poll, if (frame == null) 380 else 180)
            }
        }
    }

    private fun display(value: SignFrame?) {
        if (frame == null && value == null) return
        main.removeCallbacks(expire)
        frame = value
        image.shader = value?.shader
        if (value != null) main.postDelayed(expire, 700)
        placeBadge()
        invalidate()
    }

    private fun bounds(f: SignFrame): ZoomBounds {
        val x = video.x - this.x
        val y = video.y - this.y
        return f.signs.zoom(x, y, video.width * f.scaleX, video.height * f.scaleY)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        placeBadge()
    }

    private fun placeBadge() {
        val gps = getChildAt(0) ?: return
        val safe = ViewCompat.getRootWindowInsets(this)?.getInsets(
            WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
        getLocationInWindow(origin)
        val top = max(0, (safe?.top ?: 0) - origin[1]) + gap
        val right = min(width, rootView.width - origin[0] - (safe?.right ?: 0)) - gap
        val x = (right - gps.width).coerceAtLeast(0)
        val signs = frame?.let { bounds(it) }
        gps.x = x.toFloat()
        gps.y = if (signs != null && x < signs.right + gap && top < signs.bottom)
            signs.bottom + gap else top.toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame ?: return
        val signs = f.signs
        val area = bounds(f)
        val r = signs.radius
        canvas.save()
        canvas.translate(area.left, area.top)
        canvas.scale(2 * video.width * f.scaleX, 2 * video.height * f.scaleY)
        canvas.translate(-signs.left, -signs.top)
        // The dark backing hides any edges of the original small circles in the space between them.
        canvas.drawRoundRect(signs.left, signs.top, signs.limitX + r, signs.y + r, r * .70f, r * .70f, backing)
        canvas.drawCircle(signs.speedX, signs.y, r, image)
        canvas.drawCircle(signs.limitX, signs.y, r, image)
        canvas.restore()
    }
}

private data class SignFrame(
    val signs: SpeedSigns, val shader: BitmapShader, val scaleX: Float, val scaleY: Float
)

/** PixelCopy and colour checks stay off the UI thread, including on Android 8. */
private class CornerSampler {
    private val thread = HandlerThread("CarPlay speed signs").apply { start() }
    private val handler = Handler(thread.looper)
    private val detector = SpeedSignDetector()
    private var buffer: Bitmap? = null
    private var pixels = IntArray(0)

    fun close() { thread.quitSafely() }

    fun copy(surface: Surface, width: Int, height: Int, done: (SignFrame?) -> Unit) {
        handler.post {
            val side = min(width, height)
            val corner = Rect(0, 0, side / 2, side / 4)
            val w = min(512, corner.width())
            val h = w / 2
            val bitmap = buffer?.takeIf { it.width == w } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                .also { buffer = it; pixels = IntArray(w * h) }
            try {
                PixelCopy.request(surface, corner, bitmap, { code ->
                    if (code != PixelCopy.SUCCESS) {
                        done(null)
                    } else {
                        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                        done(detector.find(pixels, w, h)?.let { signs ->
                            // Copy just the dials. The worker can safely reuse its input bitmap immediately.
                            val l = floor(signs.left).toInt().coerceAtLeast(0)
                            val t = floor(signs.top).toInt().coerceAtLeast(0)
                            val right = ceil(signs.limitX + signs.radius).toInt().coerceAtMost(w)
                            val bottom = ceil(signs.y + signs.radius).toInt().coerceAtMost(h)
                            val crop = Bitmap.createBitmap(bitmap, l, t, right - l, bottom - t)
                            val shader = BitmapShader(crop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                            shader.setLocalMatrix(Matrix().apply { setTranslate(l.toFloat(), t.toFloat()) })
                            SignFrame(signs, shader, corner.width().toFloat() / w / width,
                                corner.height().toFloat() / h / height)
                        })
                    }
                }, handler)
            } catch (_: IllegalArgumentException) {
                done(null) // Surface was destroyed between the validity check and the copy request.
            } catch (_: IllegalStateException) {
                done(null)
            }
        }
    }
}
