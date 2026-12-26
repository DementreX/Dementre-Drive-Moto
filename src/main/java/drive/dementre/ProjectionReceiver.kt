package drive.dementre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.main.AutomationActivity
import com.andrerinas.openheadunit.main.SettingsActivity
import com.andrerinas.openheadunit.utils.Settings

internal fun receiverLink(context: Context, command: String, key: String? = null, value: String? = null): Intent {
    val uri = Uri.Builder().scheme("headunit").authority(command)
    if (key != null && !value.isNullOrBlank()) uri.appendQueryParameter(key, value.trim())
    return Intent(context, AutomationActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri.build())
}

internal fun validPhoneAddress(address: String): Boolean {
    val parts = address.trim().split('.')
    return parts.size == 4 && parts.all { part ->
        part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
    }
}

internal fun receiverSettings(context: Context, carPlay: Boolean): Intent {
    val settings = App.provide(context).settings
    if (carPlay && !settings.showsCarPlay()) settings.projectionPlatform = Settings.ProjectionPlatform.BOTH
    return Intent(context, SettingsActivity::class.java).apply {
        if (carPlay) putExtra(SettingsActivity.EXTRA_SEARCH_QUERY, "CarPlay")
    }
}

internal fun wirelessPermissions(sdk: Int): List<String> = buildList {
    if (sdk >= 31) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
    }
    if (sdk >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    else {
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

internal fun applyHeadsetSettings(settings: Settings, onDisplay: Boolean = true) {
    settings.enableAudioSink = onDisplay
    settings.useHeadUnitMicrophone = onDisplay
    if (!onDisplay) return
    settings.mapsAudioOnly = false
    settings.audioRouting = AudioRoutingPolicy.Mode.STREAMS
    settings.separateAudioStreams = false
    settings.mediaAudioStream = AudioManager.STREAM_MUSIC
    settings.useAAudioOutput = false // Use the AudioTrack output with the selected helmet route.
    settings.micInputSource = 4 // Open Headunit SCO source for Android Auto
}

internal fun sendReceiverCommand(context: Context, action: String) {
    val intent = Intent(context, AapService::class.java).setAction(action)
    if (action == AapService.ACTION_CHECK_USB) intent.putExtra(AapService.EXTRA_USER_REQUESTED, true)
    ContextCompat.startForegroundService(context, intent)
}

internal fun prepareAndroidAuto(context: Context, wireless: Boolean, byAddress: Boolean) {
    App.provide(context).settings.apply {
        projectionPlatform = Settings.ProjectionPlatform.ANDROID_AUTO
        connectionModes = setOf(if (wireless) Settings.ConnectionMode.WIFI else Settings.ConnectionMode.USB)
        if (wireless) wifiConnectionMode = if (byAddress) WifiLauncherMode.MANUAL else WifiLauncherMode.NATIVE
    }
}
