package drive.dementre

import android.annotation.SuppressLint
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
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.*

internal const val YANDEX_ZOOM = "yandex-speed-zoom"
internal const val LARGE_KEYS = "large-carplay-keys"

/** Only the video surface is sampled, so overlays cannot feed back into the detector. */
@SuppressLint("ViewConstructor") // Created only by the receiver, never inflated from XML.
internal class CarPlaySpeedLayer(
    context: Context,
    private val video: SurfaceView,
    private val pictureSize: () -> Pair<Int, Int>?,
    private val zoom: Boolean,
    private val largeKeys: Boolean = false,
    private val gps: View? = null,
    private val touch: (Double, Double, Boolean) -> Unit = { _, _, _ -> }
) : FrameLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val gap = (8 * resources.displayMetrics.density).roundToInt()
    private val backing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(6, 11, 16) }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val origin = IntArray(2)
    private var sampler: SceneSampler? = null
    private var frame: SceneFrame? = null
    private val expire = Runnable { display(null) }
    private val poll = Runnable { sample() }
    private var gesture: SceneFrame? = null
    private var outsideTap = -1L

    init { setWillNotDraw(false) }

    // Only the enlarged keypad consumes input. Use the inverse of the drawing transform,
    // including the actual video bounds, and keep it fixed until the finger lifts.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val starting = ev.actionMasked == MotionEvent.ACTION_DOWN
        val current = (if (starting) frame else gesture) ?: return false
        val pad = current.pad ?: return false
        val px = (ev.x + x - video.x) * current.w / video.width.coerceAtLeast(1)
        val py = (ev.y + y - video.y) * current.h / video.height.coerceAtLeast(1)
        if (starting) {
            if (!pad.contains(px, py) || pictureSize() != current.size) {
                outsideTap = SystemClock.uptimeMillis()
                display(null)
                return false
            }
            gesture = current
        }
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) return true
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_UP && ev.actionIndex != 0) return true
        val down = starting || ev.actionMasked == MotionEvent.ACTION_MOVE
        if (ev.actionMasked == MotionEvent.ACTION_CANCEL || !pad.contains(px, py)) {
            cancelGesture()
        } else {
            if (!down) gesture = null
            touch(pad.sourceX(px).toDouble() * current.size.first / current.w,
                pad.sourceY(py).toDouble() * current.size.second / current.h, down)
        }
        return true
    }

    private fun cancelGesture() {
        val current = gesture ?: return
        gesture = null
        val pad = current.pad ?: return
        // Release in the blank margin, never over the call key.
        touch(pad.left.toDouble() * current.size.first / current.w,
            pad.top.toDouble() * current.size.second / current.h, false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sampler = SceneSampler(zoom, largeKeys, gps != null)
        main.post(poll)
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(poll)
        main.removeCallbacks(expire)
        sampler?.close()
        sampler = null
        frame = null
        cancelGesture()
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
        worker.copy(video.holder.surface, size) { result ->
            main.post {
                if (sampler !== worker) return@post
                val age = SystemClock.uptimeMillis() - started
                display(result?.takeIf { age < 400 && pictureSize() == size && video.holder.surface.isValid &&
                    (it.pad == null || started > outsideTap + 200 || outsideTap == -1L) })
                main.postDelayed(poll, when {
                    frame?.pad != null -> 85L
                    frame != null -> 170L
                    else -> 300L
                })
            }
        }
    }

    private fun display(value: SceneFrame?) {
        if (frame == null && value == null) return
        if (value?.pad == null || value.size != frame?.size) cancelGesture()
        main.removeCallbacks(expire)
        frame = value
        if (value != null) main.postDelayed(expire, 550)
        // Removing the ComposeView disposes SpeedBadge and stops GPS updates off the map.
        if (gps != null) {
            if (value?.navigation == true) {
                if (gps.parent == null) addView(gps, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            } else if (gps.parent === this) removeView(gps)
        }
        placeBadge()
        invalidate()
    }

    private fun bounds(f: SceneFrame, signs: SpeedSigns) =
        signs.zoom(video.x - x, video.y - y, video.width.toFloat() / f.w, video.height.toFloat() / f.h)

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        placeBadge()
    }

    private fun placeBadge() {
        val badge = gps?.takeIf { it.parent === this } ?: return
        val safe = ViewCompat.getRootWindowInsets(this)?.getInsets(
            WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
        getLocationInWindow(origin)
        val top = max(0, (safe?.top ?: 0) - origin[1]) + gap
        val right = min(width, rootView.width - origin[0] - (safe?.right ?: 0)) - gap
        val x = (right - badge.width).coerceAtLeast(0)
        val signs = frame?.let { f -> f.signs?.let { bounds(f, it) } }
        badge.x = x.toFloat()
        badge.y = if (signs != null && x < signs.right + gap && top < signs.bottom)
            signs.bottom + gap else top.toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame ?: return
        val crop = f.crop ?: return
        canvas.save()
        val pad = f.pad
        if (pad != null) {
            canvas.translate(video.x - x, video.y - y)
            canvas.scale(video.width.toFloat() / f.w, video.height.toFloat() / f.h)
            canvas.translate(pad.expandedLeft, pad.top.toFloat())
            canvas.scale(pad.scale, pad.scale)
            canvas.drawBitmap(crop, 0f, 0f, image)
        } else if (f.signs != null) {
            val signs = f.signs
            val area = bounds(f, signs)
            val r = signs.radius
            canvas.translate(area.left, area.top)
            canvas.scale(2f * video.width / f.w, 2f * video.height / f.h)
            canvas.translate(-signs.left, -signs.top)
            canvas.drawRoundRect(signs.left, signs.top, signs.limitX + r, signs.y + r, r * .70f, r * .70f, backing)
            image.shader = BitmapShader(crop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setTranslate(floor(signs.left).coerceAtLeast(0f), floor(signs.top).coerceAtLeast(0f)) })
            }
            canvas.drawCircle(signs.speedX, signs.y, r, image)
            canvas.drawCircle(signs.limitX, signs.y, r, image)
            image.shader = null
        }
        canvas.restore()
    }
}

private data class SceneFrame(
    val size: Pair<Int, Int>, val w: Int, val h: Int, val navigation: Boolean,
    val signs: SpeedSigns? = null, val pad: DialPad? = null, val crop: Bitmap? = null
)

/** One bounded, reusable preview on a worker thread. Only the current overlay reaches the UI. */
private class SceneSampler(private val zoom: Boolean, private val keys: Boolean, private val gps: Boolean) {
    private val thread = HandlerThread("CarPlay display").apply { start() }
    private val handler = Handler(thread.looper)
    private val detector = SpeedSignDetector()
    private var buffer: Bitmap? = null
    private var pixels = IntArray(0)
    private var corner = IntArray(0)

    fun close() { thread.quitSafely() }

    fun copy(surface: Surface, size: Pair<Int, Int>, done: (SceneFrame?) -> Unit) {
        handler.post {
            val (width, height) = size
            val ratio = minOf(1f, 640f / min(width, height), 1440f / max(width, height))
            val w = (width * ratio).roundToInt().coerceAtLeast(1)
            val h = (height * ratio).roundToInt().coerceAtLeast(1)
            val bitmap = buffer?.takeIf { it.width == w && it.height == h } ?:
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    buffer = it
                    pixels = IntArray(w * h)
                }
            try {
                PixelCopy.request(surface, bitmap, { code ->
                    done(if (code == PixelCopy.SUCCESS) detect(bitmap, size) else null)
                }, handler)
            } catch (_: IllegalArgumentException) {
                done(null)
            } catch (_: IllegalStateException) {
                done(null)
            }
        }
    }

    private fun detect(bitmap: Bitmap, size: Pair<Int, Int>): SceneFrame? {
        val w = bitmap.width
        val h = bitmap.height
        if (min(w, h) < 80) return null
        val cw = min(w, h) / 2
        val ch = cw / 2
        if (zoom || gps) {
            if (corner.size < cw * ch) corner = IntArray(cw * ch)
            bitmap.getPixels(corner, 0, cw, 0, 0, cw, ch)
            val signs = detector.find(corner, cw, ch)
            if (signs != null) {
                if (!zoom) return SceneFrame(size, w, h, true)
                val left = floor(signs.left).toInt().coerceAtLeast(0)
                val top = floor(signs.top).toInt().coerceAtLeast(0)
                val right = ceil(signs.limitX + signs.radius).toInt().coerceAtMost(cw)
                val bottom = ceil(signs.y + signs.radius).toInt().coerceAtMost(ch)
                return SceneFrame(size, w, h, true, signs, crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top))
            }
        }
        if (!gps && !keys) return null
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val scene = CarPlayScene(pixels, w, h)
        if (keys) scene.keypad()?.let { pad ->
            val crop = Bitmap.createBitmap(bitmap, pad.left, pad.top, pad.right - pad.left, pad.bottom - pad.top)
            return SceneFrame(size, w, h, false, pad = pad, crop = crop)
        }
        return if (gps && scene.hasMapPointer()) SceneFrame(size, w, h, true) else null
    }
}
