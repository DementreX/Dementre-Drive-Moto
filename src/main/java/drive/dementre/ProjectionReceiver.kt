package drive.dementre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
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

internal data class ProjectionState(
    val carPlay: Phase = Phase.Idle,
    val wireless: Boolean = false,
    val listening: Boolean = false,
    val live: Boolean = false,
    val androidAuto: Boolean = false,
    val androidWifi: Boolean = false
)

internal fun currentProjection(context: Context): ProjectionState {
    val service = AapService.instance
    val wired = service?.carPlayNativeManagerIfMade
    val radio = service?.carPlayWirelessManagerIfMade
    val useRadio = radio?.isLive == true || (wired?.isLive != true && radio?.isListening == true)
    val comm = App.provide(context).commManager
    return ProjectionState(
        carPlay = (if (useRadio) radio?.phase?.value else wired?.phase?.value) ?: Phase.Idle,
        wireless = useRadio,
        listening = radio?.isListening == true,
        live = wired?.isLive == true || radio?.isLive == true,
        androidAuto = comm.isConnected, androidWifi = comm.isWirelessSession
    )
}

internal fun sendReceiverCommand(context: Context, action: String) {
    val intent = Intent(context, AapService::class.java).setAction(action)
    if (action == AapService.ACTION_CHECK_USB) intent.putExtra(AapService.EXTRA_USER_REQUESTED, true)
    ContextCompat.startForegroundService(context, intent)
}

internal fun connectCarPlay(context: Context, wireless: Boolean): String {
    val component = App.provide(context)
    if (component.commManager.isBusy) return "Сначала отключите Android Auto"
    val active = currentProjection(context)
    if (active.live) {
        context.startActivity(CarPlayNativeActivity.intent(context))
        return ""
    }
    if (!CarPlayIdentityFile.present(context)) return "Импортируйте MFi Identity"
    if (wireless && wirelessPermissions(Build.VERSION.SDK_INT).any {
            context.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }) return "Разрешите беспроводное подключение в настройках Android"
    if (active.listening && !wireless) return "Сначала остановите беспроводной приём"
    component.settings.apply {
        projectionPlatform = Settings.ProjectionPlatform.CARPLAY
        connectionModes = setOf(if (wireless) Settings.ConnectionMode.WIFI else Settings.ConnectionMode.USB)
        carPlayNativeEnabled = true
        autoStartOnUsb = !wireless
        if (!wireless) {
            listenForUsbDevices = true
            usbConnectOnPlugIn = true
        }
        applyHeadsetSettings(this)
    }
    sendReceiverCommand(context, if (wireless) AapService.ACTION_DRIVE_CARPLAY_WIFI else AapService.ACTION_CHECK_USB)
    return if (wireless) "Запуск беспроводного приёмника…" else "Ищем iPhone. Разрешите доступ к USB и подтвердите доверие на iPhone."
}

internal fun prepareAndroidAuto(context: Context, wireless: Boolean, byAddress: Boolean) {
    App.provide(context).settings.apply {
        projectionPlatform = Settings.ProjectionPlatform.ANDROID_AUTO
        connectionModes = setOf(if (wireless) Settings.ConnectionMode.WIFI else Settings.ConnectionMode.USB)
        if (wireless) wifiConnectionMode = if (byAddress) WifiLauncherMode.MANUAL else WifiLauncherMode.NATIVE
    }
}
