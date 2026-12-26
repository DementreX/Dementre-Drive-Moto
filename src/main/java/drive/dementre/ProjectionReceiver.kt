package drive.dementre

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

internal const val RECEIVER_PACKAGE = "com.andrerinas.headunitrevived"
internal const val RECEIVER_RELEASE = "https://github.com/andreknieriem/open-headunit/releases/tag/v.4.2.2"

internal enum class ReceiverInstall { Missing, Incompatible, Ready }

internal fun receiverInstall(context: Context): ReceiverInstall {
    val pm = context.packageManager
    return try {
        @Suppress("DEPRECATION")
        val info = pm.getPackageInfo(RECEIVER_PACKAGE, 0)
        @Suppress("DEPRECATION")
        if (info.versionCode >= 133 && pm.resolveActivity(receiverLink("connect"), 0) != null) {
            ReceiverInstall.Ready
        } else ReceiverInstall.Incompatible
    } catch (_: PackageManager.NameNotFoundException) {
        ReceiverInstall.Missing
    }
}

internal fun receiverLink(command: String, key: String? = null, value: String? = null): Intent {
    val uri = Uri.Builder().scheme("headunit").authority(command)
    if (key != null && !value.isNullOrBlank()) uri.appendQueryParameter(key, value.trim())
    return Intent(Intent.ACTION_VIEW, uri.build()).setPackage(RECEIVER_PACKAGE)
}

internal fun validPhoneAddress(address: String): Boolean {
    val parts = address.trim().split('.')
    return parts.size == 4 && parts.all { part ->
        part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
    }
}

private fun commandIntent(command: String) = Intent("com.andrerinas.openheadunit.ACTION_" + command)
    .setComponent(ComponentName(RECEIVER_PACKAGE, "com.andrerinas.openheadunit.automation.AutomationReceiver"))

internal fun raiseProjection(context: Context) {
    context.sendBroadcast(commandIntent("RAISE_PROJECTION"))
}

internal enum class ReceiverSession { Unknown, Idle, Wired, Wifi }

private suspend fun receiverReply(context: Context, intent: Intent): JSONObject? {
    return withTimeoutOrNull(3500) {
        suspendCancellableCoroutine { continuation ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!continuation.isActive) return
                    val reply = resultData?.let { runCatching { JSONObject(it) }.getOrNull() }
                    continuation.resume(reply)
                }
            }
            context.sendOrderedBroadcast(intent, null, receiver, null, Activity.RESULT_CANCELED, null, null)
        }
    }
}

internal suspend fun querySession(context: Context): ReceiverSession {
    val reply = receiverReply(context, commandIntent("QUERY_STATE"))
    return when (reply?.opt("connected")) {
        true -> if (reply.optBoolean("wireless")) ReceiverSession.Wifi else ReceiverSession.Wired
        false -> ReceiverSession.Idle
        else -> ReceiverSession.Unknown
    }
}

internal enum class HeadsetPairing { Display, Phone }

internal fun headsetSettings(pairing: HeadsetPairing): JSONObject {
    val display = pairing == HeadsetPairing.Display
    val values = JSONObject().put("enable-audio-sink", display).put("use-head-unit-microphone", display)
    if (display) {
        values.put("maps-audio-only", false)
            .put("audio-routing", 1) // Open Headunit STREAMS mode
            .put("separate-audio-streams", false)
            .put("media-audio-stream", android.media.AudioManager.STREAM_MUSIC)
            .put("mic-input-source", 4) // Open Headunit Bluetooth SCO input
    }
    return JSONObject().put("format", "open-headunit-settings").put("version", 1).put("settings", values)
}

internal enum class ProfileResult { Applied, ConfigurationDisabled, Unconfirmed }

internal suspend fun applyHeadsetSettings(context: Context, pairing: HeadsetPairing): ProfileResult {
    val backup = headsetSettings(pairing)
    val intent = commandIntent("SET_SETTINGS").putExtra("json", backup.toString())
    val reply = receiverReply(context, intent) ?: return ProfileResult.Unconfirmed
    if (reply.optString("error").contains("external configuration is off", ignoreCase = true)) {
        return ProfileResult.ConfigurationDisabled
    }
    return if (reply.optBoolean("ok") && reply.optInt("skipped", -1) == 0 &&
        reply.optInt("imported", -1) == backup.getJSONObject("settings").length()) ProfileResult.Applied
    else ProfileResult.Unconfirmed
}
