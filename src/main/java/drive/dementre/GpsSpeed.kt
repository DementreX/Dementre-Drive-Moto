package drive.dementre

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.roundToInt

internal const val SPEED_ENABLED = "speed-enabled"
internal const val MAX_SPEED_AGE_MS = 4_000L

internal fun Context.hasPreciseLocation() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun speedKmh(metresPerSecond: Float?, ageMs: Long, uncertainty: Float?): Int? {
    if (metresPerSecond == null || !metresPerSecond.isFinite() || metresPerSecond < 0f) return null
    if (ageMs !in 0 until MAX_SPEED_AGE_MS) return null
    if (uncertainty != null && (!uncertainty.isFinite() || uncertainty !in 0f..3f)) return null
    return (metresPerSecond * 3.6).roundToInt()
}

/** Only speed and the monotonic age of a fix are used. Coordinates never leave the listener. */
internal class GpsSpeed(context: Context, private val display: (Int?) -> Unit) : LocationListener {
    private val app = context.applicationContext
    private val manager = app.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { display(null) }
    private var active = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (active || !app.hasPreciseLocation() || manager == null) return
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this, Looper.getMainLooper())
            active = true
        } catch (_: SecurityException) {
            display(null)
        } catch (_: IllegalArgumentException) {
            // Some tablets have no GPS provider.
            display(null)
        }
    }

    fun stop() {
        if (!active) return
        active = false
        handler.removeCallbacks(expire)
        try { manager?.removeUpdates(this) } catch (_: SecurityException) { }
    }

    override fun onLocationChanged(location: Location) {
        if (!active) return
        handler.removeCallbacks(expire)
        val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000L
        val speed = speedKmh(
            if (location.hasSpeed()) location.speed else null, age,
            if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null
        )
        display(speed)
        if (speed != null) handler.postDelayed(expire, MAX_SPEED_AGE_MS - age)
    }

    override fun onProviderDisabled(provider: String) {
        handler.removeCallbacks(expire)
        if (active) display(null)
    }
    override fun onProviderEnabled(provider: String) = Unit
    @Deprecated("Required on Android 8 and 9")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
}
