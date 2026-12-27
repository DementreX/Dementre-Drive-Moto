package drive.receiver

import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayAudioRouting
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AudioPacketOpener
import com.andrerinas.openheadunit.connection.carplaynative.airplay.HidDevices
import com.andrerinas.openheadunit.connection.carplaynative.airplay.SetupNegotiation
import com.andrerinas.openheadunit.connection.carplaynative.codec.PlistValue
import com.andrerinas.openheadunit.connection.carplaynative.crypto.CarPlayCrypto
import com.andrerinas.openheadunit.connection.carplaynative.crypto.Nonces
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Csm
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2FormatException
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Frame
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Messages
import java.io.Closeable
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One instance per authenticated CarPlay control connection. No caller details leave CarPlay. */
class CarPlayPhone(private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }) : Closeable {
    data class Call(val id: Long, val active: Boolean)
    class Playback(val playing: Boolean)
    interface Voice : Closeable {
        fun play(pcm: ByteArray)
    }

    fun interface VoiceFactory {
        fun open(rate: Int, frames: Int, eld: Boolean, transmit: (ByteArray) -> Unit): Voice?
    }

    companion object {
        private val serial = AtomicLong()
        private val current = MutableStateFlow<CarPlayPhone?>(null)
        val route = current.asStateFlow()
        private val state = MutableStateFlow<Call?>(null)
        val call = state.asStateFlow()
        private val player = MutableStateFlow<Playback?>(null)
        val playback = player.asStateFlow()
        @Volatile var factory: VoiceFactory? = null
    }

    private var id = 0L
    private var closed = false
    private var voice: Voice? = null
    private var ringing = false
    private var lastPlayback: Playback? = null
    @Volatile private var phoneHasAudio: Boolean? = null
    @Volatile private var lastMedia = -1L
    private var sendCommand: ((PlistValue.Dict) -> Boolean)? = null
    private var lastRequest = -1L

    @Synchronized fun attachAudioControl(send: (PlistValue.Dict) -> Boolean) {
        if (closed) return
        sendCommand = send
        current.value = this
    }

    /** Only authenticated media packets count. A playback status alone can mean local iPhone audio. */
    fun noteMedia() { lastMedia = now() }
    fun receivingMedia(): Boolean {
        val stamp = lastMedia
        return stamp >= 0 && now() - stamp in 0..2500
    }

    /** Queue one audio-only request. Do not send play/pause, interrupt a call or target a stale phone. */
    @Synchronized fun requestAudio(): Boolean {
        if (closed || current.value !== this || call.value != null || receivingMedia()) return false
        val time = now()
        if (lastRequest >= 0 && time - lastRequest < 3000) return false
        if (sendCommand?.invoke(audioCommand()) != true) return false
        lastRequest = time
        return true
    }

    // iAP2 status fields as in LIVI iap2-csm and livi-helper-stack/events.rs.
    // Ignore caller identity, phone numbers, album artwork and incomplete updates.
    @Synchronized fun status(frame: Iap2Frame) {
        if (closed) return
        try {
            when (frame.messageId) {
                Iap2Messages.CALL_STATE_UPDATE -> {
                    when (frame.first(2)?.singleOrNull()?.toInt()) {
                        0 -> end()
                        2 -> { ringing = true; setCall(false) }
                        1, 3, 4, 5, 6 -> { ringing = false; setCall(true) }
                    }
                }
                Iap2Messages.NOW_PLAYING_UPDATE -> {
                    val attrs = frame.first(1) ?: return
                    val status = Iap2Csm.parseParams(attrs).firstOrNull { it.id == 0 }?.payload?.singleOrNull()?.toInt() ?: return
                    if (status !in 0..4) return
                    lastPlayback = Playback(status != 0 && status != 2)
                    player.value = lastPlayback
                }
            }
        } catch (_: Iap2FormatException) { /* A truncated optional update cannot end the session. */ }
    }

    // See LIVI livi-cp/stack/commands.rs. Partial modesChanged messages leave other fields intact.
    @Synchronized fun command(message: PlistValue.Dict?) {
        if (closed || message?.get("type")?.asText != "modesChanged") return
        val params = message["params"] as? PlistValue.Dict ?: return
        fun find(list: String, key: String) = params[list]?.asItems?.filterIsInstance<PlistValue.Dict>()
            ?.firstOrNull { it[key]?.asLong == 2L }
        find("resources", "resourceID")?.get("entity")?.asLong?.let { phoneHasAudio = it == 1L }
        val phone = find("appStates", "appStateID") ?: return
        val live = phone["entity"]?.asLong?.let { it == 1L } ?: phone["state"]?.asBool ?: return
        if (!live) end() else if (id == 0L) setCall(false)
    }

    /** Return the main audio resource before a resume if the phone explicitly relinquished it. */
    fun beforeHid(uid: Long, report: ByteArray): PlistValue.Dict? {
        if (uid != HidDevices.MEDIA_UID || phoneHasAudio != false ||
            report.singleOrNull()?.toInt() !in listOf(1, 3) || call.value != null) return null
        return audioCommand()
    }

    private fun audioCommand(): PlistValue.Dict {
        val audio = PlistValue.dict("resourceID" to PlistValue.Integer(2), "transferType" to PlistValue.Integer(2))
        return PlistValue.dict("type" to PlistValue.Text("changeModes"),
            "params" to PlistValue.dict("resources" to PlistValue.Items(listOf(audio))))
    }

    private fun setCall(active: Boolean) {
        if (id == 0L) id = serial.incrementAndGet()
        state.value = Call(id, active)
    }

    private fun end() {
        val previous = state.value
        if (previous?.id == id) state.compareAndSet(previous, null)
        id = 0
        ringing = false
        voice?.close()
        voice = null
    }

    /** A telephone stream with a return port signals two-way audio. Never open on media, alerts or Siri. */
    @Synchronized fun open(
        stream: SetupNegotiation.Stream.Audio, shared: ByteArray, send: (ByteArray, Int) -> Unit,
    ): Voice? {
        if (closed || stream.type != 100 || !stream.audioType.equals("telephony", true) ||
            stream.peerPort !in 1..65535) return null
        val connection = stream.connectionId ?: return null
        val format = AirPlayAudioRouting.formatFor(stream.formatBits)
        val eld = format.codec == AirPlayAudioRouting.Codec.AAC_ELD
        if (format.channels != 1 || (!eld && format.codec != AirPlayAudioRouting.Codec.LPCM)) return null
        val rate = format.sampleRate
        val frames = stream.framesPerPacket.takeIf { it in 1..640 } ?: if (eld) EldCodec.DEFAULT_FRAMES else minOf(rate / 50, 480)
        if (eld && frames != 480 && frames != 512) return null
        if (!ringing) setCall(true)
        val owner = id
        val open = factory ?: return null
        val encoder = VoicePackets(shared, connection)
        val channel = open.open(rate, frames, eld) { body ->
            if (state.value?.let { it.id == owner && it.active } == true) {
                if (eld) send(encoder.encoded(body, frames), stream.peerPort)
                else if (body.size == frames * 2) send(encoder.packet(body), stream.peerPort)
            }
        }
        voice = channel
        return channel
    }

    @Synchronized fun endStream() {
        voice?.close()
        voice = null
        if (!ringing) end()
    }

    @Synchronized override fun close() {
        closed = true
        sendCommand = null
        current.compareAndSet(this, null)
        player.compareAndSet(lastPlayback, null)
        end()
    }
}

/** CarPlay microphone RTP layout, as documented by xcertplay MicrophonePacketizer.
 * The input direction uses a separate key. A repeated SETUP must not reuse a nonce.
 */
class VoicePackets(shared: ByteArray, connection: String) {
    private val key = CarPlayCrypto.hkdfSha512(shared, ("DataStream-Salt" + connection).toByteArray(),
        "DataStream-Input-Encryption-Key".toByteArray())
    private var counter = SecureRandom().nextLong().ushr(1)
    private var seq = 0
    private var samples = 0

    fun packet(pcm: ByteArray): ByteArray {
        require(pcm.size in 2..1280 && pcm.size % 2 == 0)
        return encoded(pcm.copyOf().also(AudioPacketOpener::swapS16InPlace), pcm.size / 2)
    }

    fun encoded(payload: ByteArray, frames: Int): ByteArray {
        require(payload.size in 1..1280 && frames in 1..640)
        val header = ByteBuffer.allocate(12).put(0x80.toByte()).put(100.toByte())
            .putShort(seq++.toShort()).putInt(samples).putInt(0).array()
        samples += frames
        val nonce = Nonces.counter(counter++)
        val sealed = CarPlayCrypto.chachaSeal(key, nonce, payload, header.copyOfRange(4, 12))
        return header + sealed + nonce.copyOfRange(4, 12)
    }
}
