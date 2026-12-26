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

internal suspend fun querySession(context: Context): ReceiverSession {
    return withTimeoutOrNull(3500) {
        suspendCancellableCoroutine { continuation ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!continuation.isActive) return
                    val json = resultData?.let { runCatching { JSONObject(it) }.getOrNull() }
                    val state = when (json?.opt("connected")) {
                        true -> if (json.optBoolean("wireless")) ReceiverSession.Wifi else ReceiverSession.Wired
                        false -> ReceiverSession.Idle
                        else -> ReceiverSession.Unknown
                    }
                    continuation.resume(state)
                }
            }
            context.sendOrderedBroadcast(commandIntent("QUERY_STATE"), null, receiver, null,
                Activity.RESULT_CANCELED, null, null)
        }
    } ?: ReceiverSession.Unknown
}
