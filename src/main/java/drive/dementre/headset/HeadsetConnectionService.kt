package drive.dementre.headset

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telecom.*
import android.view.KeyEvent
import com.andrerinas.openheadunit.aap.AapService
import drive.receiver.CarPlayPhone
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/** Project only CarPlay calls into Android Telecom. HFP answer/hang-up commands go to the
 * self-managed Connection, independently of which app Android considers the current player.
 */
class HeadsetConnectionService : ConnectionService() {
    companion object {
        private const val CALL_ID = "drive.dementre.CARPLAY_CALL"
        private var connected: HeadsetCall? = null
        private var requested: Long? = null
        private fun handle(context: Context) =
            PhoneAccountHandle(ComponentName(context, HeadsetConnectionService::class.java), "carplay")

        fun observe(context: Context) {
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                CarPlayPhone.call.collectLatest { call ->
                    if (call == null || !CarPlayVoice.enabled(context)) {
                        clear()
                        return@collectLatest
                    }
                    if (requested != null && requested != call.id) clear()
                    if (requested == call.id) {
                        if (call.active) connected?.activate()
                        return@collectLatest
                    }
                    // Coalesce the modes grant and an immediately following duplex SETUP.
                    if (!call.active) delay(300)
                    if (CarPlayPhone.call.value != call || !CarPlayVoice.enabled(context)) return@collectLatest
                    val manager = context.getSystemService(TelecomManager::class.java) ?: return@collectLatest
                    val account = handle(context)
                    try {
                        manager.registerPhoneAccount(PhoneAccount.builder(account, "Dementre Drive")
                            .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                            .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_SIP)).build())
                        requested = call.id
                        manager.addNewIncomingCall(account, Bundle().apply {
                            putLong(CALL_ID, call.id)
                            putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                                Uri.fromParts(PhoneAccount.SCHEME_SIP, "carplay", null))
                        })
                    } catch (_: RuntimeException) {
                        unavailable(call.id)
                    }
                }
            }
        }

        private fun unavailable(id: Long) {
            if (CarPlayPhone.call.value?.id != id) return
            requested = null
            CarPlayVoice.status.value = "Android не подключил кнопки звонков. Используйте экран CarPlay."
        }

        fun clear() {
            requested = null
            connected?.finish()
            connected = null
            CarPlayVoice.muted = false
        }
    }

    override fun onCreateIncomingConnection(manager: PhoneAccountHandle?, request: ConnectionRequest): Connection {
        val call = CarPlayPhone.call.value
        if (call == null || request.accountHandle != handle(this) || request.extras?.getLong(CALL_ID) != call.id ||
            requested != call.id || !CarPlayVoice.enabled(this) || connected != null) {
            return Connection.createFailedConnection(DisconnectCause(DisconnectCause.CANCELED))
        }
        return HeadsetCall(call.id).also {
            connected = it
            it.setAddress(request.address, TelecomManager.PRESENTATION_ALLOWED)
            if (call.active) it.activate() else it.setRinging()
        }
    }

    override fun onCreateIncomingConnectionFailed(manager: PhoneAccountHandle?, request: ConnectionRequest) {
        request.extras?.getLong(CALL_ID)?.let { unavailable(it) }
    }

    private class HeadsetCall(val id: Long) : Connection() {
        init {
            connectionProperties = PROPERTY_SELF_MANAGED
            connectionCapabilities = CAPABILITY_MUTE
            setAudioModeIsVoip(true)
            setCallerDisplayName("iPhone · CarPlay", TelecomManager.PRESENTATION_ALLOWED)
        }

        @Suppress("DEPRECATION")
        fun activate() {
            setActive()
            setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
        }

        fun finish() {
            setDisconnected(DisconnectCause(DisconnectCause.REMOTE))
            destroy()
        }

        private fun command(key: Int) {
            val call = CarPlayPhone.call.value ?: return
            if (call.id != id || connected !== this) return
            AapService.instance?.carPlayMedia?.phoneButton(call, key)
        }

        override fun onAnswer() = command(KeyEvent.KEYCODE_CALL)
        override fun onAnswer(videoState: Int) = onAnswer()
        override fun onReject() = command(KeyEvent.KEYCODE_ENDCALL)
        override fun onDisconnect() = command(KeyEvent.KEYCODE_ENDCALL)
        override fun onAbort() = onDisconnect()
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCallAudioStateChanged(state: CallAudioState) {
            if (connected === this) CarPlayVoice.muted = state.isMuted
        }
        override fun onMuteStateChanged(isMuted: Boolean) {
            if (connected === this) CarPlayVoice.muted = isMuted
        }
    }
}
