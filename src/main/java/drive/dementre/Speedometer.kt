package drive.dementre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayTouchReport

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

@Composable
private fun SpeedSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Switch(checked = checked, onCheckedChange = null)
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
    var zoom by remember { mutableStateOf(prefs.getBoolean(YANDEX_ZOOM, true)) }
    var keys by remember { mutableStateOf(prefs.getBoolean(LARGE_KEYS, true)) }
    var denied by remember { mutableStateOf(false) }
    var precise by remember(visible) { mutableStateOf(context.hasPreciseLocation()) }
    fun enable(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean(SPEED_ENABLED, value).apply()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        precise = context.hasPreciseLocation()
        denied = !precise
        enable(precise)
    }
    val showing = enabled && precise
    Text("Dementre Drive", style = MaterialTheme.typography.headlineMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true to "Мото", false to "Авто").forEach { (moto, label) ->
            FilterChip(selected = motorcycle == moto, onClick = { setMode(moto) }, label = { Text(label) })
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        SpeedSwitch("Спидометр GPS", showing) { value ->
            if (!value || precise) enable(value)
            else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
        SpeedSwitch("Яндекс ×2", zoom) { value ->
            zoom = value
            prefs.edit().putBoolean(YANDEX_ZOOM, zoom).apply()
        }
        SpeedSwitch("Крупные кнопки набора", keys) { value ->
            keys = value
            prefs.edit().putBoolean(LARGE_KEYS, value).apply()
        }
    }
    if (showing) Text("Спидометр появится на карте в CarPlay.", style = MaterialTheme.typography.bodySmall)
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

/** The overlays sit above the video and below the connection screen. */
internal fun CarPlayNativeActivity.showSpeed(show: Boolean) {
    val container = findViewById<FrameLayout>(R.id.carplay_box_container) ?: return
    container.findViewWithTag<View>(SPEED_TAG)?.let { container.removeView(it) }
    if (!show || isFinishing) return
    val prefs = getSharedPreferences("dashboard", Context.MODE_PRIVATE)
    val gps = hasPreciseLocation() && prefs.getBoolean(SPEED_ENABLED, true)
    val zoom = prefs.getBoolean(YANDEX_ZOOM, true)
    val keys = prefs.getBoolean(LARGE_KEYS, true)
    if (!gps && !zoom && !keys) return
    val video = findViewById<SurfaceView>(R.id.carplay_box_view) ?: return
    val service = AapService.instance ?: return
    val wired = service.carPlayNativeManagerIfMade?.takeIf { it.isLive }
    val wireless = if (wired == null) service.carPlayWirelessManagerIfMade?.takeIf { it.isLive } else null
    val layer = CarPlaySpeedLayer(this, video,
        pictureSize = { wired?.videoSize?.value ?: wireless?.videoSize?.value },
        zoom = zoom, largeKeys = keys,
        gps = if (gps) ComposeView(this).apply { setContent { SpeedBadge() } } else null
    ) { x, y, down ->
        val contacts = listOf(AirPlayTouchReport.Contact(0, x, y, down))
        if (wired != null) wired.sendTouch(contacts) else wireless?.sendTouch(contacts)
    }
    layer.tag = SPEED_TAG
    val loading = container.findViewById<View>(R.id.carplay_loading_overlay)
    container.addView(layer, container.indexOfChild(loading), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
}
