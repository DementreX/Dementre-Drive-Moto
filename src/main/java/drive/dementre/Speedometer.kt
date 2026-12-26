package drive.dementre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity

@Composable
private fun SpeedBadge() {
    val context = LocalContext.current
    var speed by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(context) {
        val gps = GpsSpeed(context) { speed = it }
        gps.start()
        onDispose { gps.stop() }
    }
    val compact = LocalConfiguration.current.screenHeightDp < 420
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier.background(Color(0xED071218), shape).border(1.dp, Color(0x6671E1C5), shape)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(speed?.toString() ?: "—", color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = if (compact) 42.sp else 54.sp, lineHeight = if (compact) 46.sp else 58.sp, maxLines = 1)
        Text("км/ч", color = Color(0xFF91F4DB), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DriveHeader(
    visible: Boolean, motorcycle: Boolean, setMode: (Boolean) -> Unit, open: (Intent) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("dashboard", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean(SPEED_ENABLED, true)) }
    var denied by remember { mutableStateOf(false) }
    var precise by remember(visible) { mutableStateOf(context.hasPreciseLocation()) }
    fun enable(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean(SPEED_ENABLED, value).apply()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        precise = context.hasPreciseLocation()
        denied = !precise
        if (precise) enable(true)
    }
    val showing = enabled && precise
    if (visible && showing) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SpeedBadge() }
    } else {
        Text("Dementre Drive", style = MaterialTheme.typography.headlineMedium)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true to "Мото", false to "Авто").forEach { (moto, label) ->
            FilterChip(selected = motorcycle == moto, onClick = { setMode(moto) }, label = { Text(label) })
        }
        FilterChip(selected = showing, label = { Text("Скорость GPS") }, onClick = {
            if (precise) enable(!showing)
            else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        })
    }
    if (denied && !precise) {
        Text("Для спидометра нужен доступ к точной геопозиции во время использования приложения.")
        TextButton(onClick = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"))) }) { Text("Разрешения приложения") }
    } else if (showing && visible && context.getSystemService(LocationManager::class.java)
            ?.isProviderEnabled(LocationManager.GPS_PROVIDER) != true) {
        TextButton(onClick = { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
            Text("Проверить настройки GPS")
        }
    }
}

private const val SPEED_TAG = "drive.dementre.speed"

/** A window-local badge above the video and below the connecting screen. Never intercept map gestures. */
internal fun CarPlayNativeActivity.showSpeed(show: Boolean) {
    val container = findViewById<FrameLayout>(R.id.carplay_box_container) ?: return
    container.findViewWithTag<View>(SPEED_TAG)?.let { container.removeView(it) }
    if (!show || isFinishing || !hasPreciseLocation() ||
        !getSharedPreferences("dashboard", Context.MODE_PRIVATE).getBoolean(SPEED_ENABLED, true)) return

    val badge = object : FrameLayout(this) {
        override fun dispatchTouchEvent(ev: MotionEvent) = false
    }.apply {
        tag = SPEED_TAG
        addView(ComposeView(context).apply { setContent { SpeedBadge() } })
    }
    val params = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
    val gap = (6 * resources.displayMetrics.density).toInt()
    params.topMargin = gap
    badge.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val insets = ViewCompat.getRootWindowInsets(container)
        val safeTop = insets?.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.statusBars())?.top ?: 0
        val origin = IntArray(2)
        container.getLocationInWindow(origin)
        badge.translationY = (safeTop - origin[1] - container.paddingTop).coerceAtLeast(0).toFloat()
    }
    val loading = container.findViewById<View>(R.id.carplay_loading_overlay)
    container.addView(badge, container.indexOfChild(loading), params)
}
