package drive.dementre.headset

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.os.Build
import android.os.SystemClock
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import drive.receiver.CarPlayPhone
import drive.receiver.EldCodec
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock

internal object CarPlayVoice {
    const val ENABLED = "carplay-headset-calls"
    @Volatile var transientVoice: String? = null
    @Volatile var muted = false
    val status = MutableStateFlow("")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var current: Duplex? = null

    fun enabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences("headset-routes", Context.MODE_PRIVATE)
        // If Android hides the Bluetooth address, require selection again after process death.
        return prefs.getBoolean(ENABLED, false) && (prefs.contains("voice") || transientVoice != null)
    }

    fun install(context: Context) {
        CarPlayPhone.factory = CarPlayPhone.VoiceFactory { rate, frames, eld, transmit ->
            if (!enabled(context)) null
            else synchronized(this) {
                current?.close()
                Duplex(context, rate, frames, eld, transmit).also { current = it; it.start() }
            }
        }
    }

    fun stop() {
        current?.close()
        status.value = ""
    }

    private class Duplex(
        val context: Context, val rate: Int, val frames: Int, val eld: Boolean, val transmit: (ByteArray) -> Unit,
    ) : CarPlayPhone.Voice {
        private val downlink = ArrayBlockingQueue<ByteArray>(8)
        private val audio = context.getSystemService(AudioManager::class.java)
        private var job: Job? = null

        fun start() {
            status.value = "Подключаем голосовой канал гарнитуры…"
            job = scope.launch {
                try {
                    voiceLock.withLock { connect() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (current === this@Duplex) status.value = when (e) {
                        is SecurityException -> "Разрешите микрофон и доступ к устройствам поблизости"
                        is IOException -> e.message ?: "Потеряна связь с гарнитурой"
                        else -> "Android не открыл голосовой канал гарнитуры"
                    }
                }
            }
        }

        private suspend fun connect() {
            if (!enabled(context)) return
            // Some phones prepare their audio sockets before the user answers.
            if (CarPlayPhone.call.first { it?.active != false } == null) return
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                throw SecurityException()
            val selected = context.getSharedPreferences("headset-routes", Context.MODE_PRIVATE)
                .getString("voice", null) ?: transientVoice ?: return
            val port = withTimeoutOrNull(4000L) {
                var match: HeadsetPort? = null
                while (match == null) {
                    val outputs = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices
                        else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
                    val ports = outputs.mapNotNull { it.describeHeadset(context, false) }
                        .filter { it.profile != Profile.Stereo }
                    if (audio.mode != AudioManager.MODE_RINGTONE) match = selectedPort(ports, selected)
                    if (match == null) delay(100)
                }
                match
            } ?: throw IOException("Выберите гарнитуру в разделе «Голосовая связь»")
            val claim = MicRecorder.foregroundClaim
            if (claim == null || !claim.claim()) throw IOException("Откройте CarPlay и разрешите доступ к микрофону")
            try {
                withVoiceRoute(audio, port, rate, true) { mic, input, speaker ->
                    val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    if (min <= 0) throw IOException("Формат звука звонка недоступен")
                    val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(rate).build())
                        .setBufferSizeInBytes(maxOf(min, rate / 5)).build()
                    try {
                        if (!track.setPreferredDevice(speaker)) throw IOException("Гарнитура не принимает звонок")
                        track.play()
                        val silence = ByteArray(maxOf(min, rate / 5))
                        track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
                        val deadline = SystemClock.elapsedRealtime() + 3000L
                        while (track.routedDevice?.id != speaker.id) {
                            if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Нет звука в гарнитуре")
                            delay(25)
                        }
                        downlink.clear()
                        val codec = if (eld) EldCodec(rate, frames, true) else null
                        codec.use { pump(mic, input, track, speaker, it) }
                    } finally {
                        track.release()
                    }
                }
            } finally {
                claim.release()
            }
        }

        private suspend fun pump(mic: AudioRecord, input: AudioDeviceInfo, track: AudioTrack, speaker: AudioDeviceInfo, codec: EldCodec?) {
            val buffer = ByteArray(frames * 2)
            var received = 0
            var pending: ByteArray? = null
            var written = 0
            fun checkRoute() {
                if (mic.routedDevice?.id != input.id || track.routedDevice?.id != speaker.id ||
                    audio.mode == AudioManager.MODE_IN_CALL) throw IOException("Голосовой канал гарнитуры отключён")
            }
            while (currentCoroutineContext().isActive && current === this && enabled(context)) {
                checkRoute()
                val data = pending ?: downlink.poll()
                if (data != null) {
                    val n = track.write(data, written, data.size - written, AudioTrack.WRITE_NON_BLOCKING)
                    if (n < 0) throw IOException("Гарнитура перестала принимать звук")
                    written += n
                    pending = if (written == data.size) { written = 0; null } else data
                }
                val count = mic.read(buffer, received, buffer.size - received, AudioRecord.READ_NON_BLOCKING)
                if (count < 0) throw IOException("Гарнитура перестала передавать голос")
                received += count
                if (received == buffer.size) {
                    checkRoute()
                    currentCoroutineContext().ensureActive()
                    if (current !== this || !enabled(context)) break
                    if (muted) buffer.fill(0)
                    if (codec == null) transmit(buffer) else codec.process(buffer) {
                        checkRoute()
                        if (current === this && enabled(context) && !muted) transmit(it)
                    }
                    status.value = if (muted) "Микрофон отключён" else "Микрофон гарнитуры передаёт голос в CarPlay"
                    received = 0
                }
                if (count == 0) delay(4)
            }
        }

        override fun play(pcm: ByteArray) {
            if (job?.isActive == true && !downlink.offer(pcm)) {
                downlink.poll()
                downlink.offer(pcm)
            }
        }

        override fun close() {
            job?.cancel()
            downlink.clear()
            synchronized(CarPlayVoice) {
                if (current === this) {
                    current = null
                    status.value = ""
                }
            }
        }
    }
}
