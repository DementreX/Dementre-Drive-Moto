package drive.dementre.headset

import android.annotation.SuppressLint
import android.media.*
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.math.*

private fun unavailable(): Nothing = throw IOException("Выбранный Bluetooth-маршрут недоступен")

// Start muted. Only sound the probe after Android reports the selected port as the active sink.
internal suspend fun checkOutput(audio: AudioManager, port: HeadsetPort): String {
    val output = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.matches(port) } ?: unavailable()
    val rate = 16000
    val samples = ShortArray(rate / 4) { i ->
        val ramp = minOf(i, rate / 4 - 1 - i, 160) / 160.0
        (sin(2 * PI * 640 * i / rate) * 2700 * ramp).toInt().toShort()
    }
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(rate).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
    try {
        if (!track.setPreferredDevice(output) || track.write(samples, 0, samples.size) != samples.size ||
            track.setLoopPoints(0, samples.size, -1) != AudioTrack.SUCCESS ||
            track.setVolume(0f) != AudioTrack.SUCCESS) unavailable()
        track.play()
        val until = SystemClock.elapsedRealtime() + 3000
        while (track.routedDevice?.matches(port) != true) {
            if (SystemClock.elapsedRealtime() >= until) unavailable()
            delay(40)
        }
        if (track.setVolume(1f) != AudioTrack.SUCCESS) unavailable()
        repeat(15) {
            delay(40)
            if (track.routedDevice?.matches(port) != true) unavailable()
        }
        return "Android подтвердил вывод через ${port.label}. Сигнал воспроизведён."
    } finally {
        track.release()
    }
}

// The diagnostic and the real call must never compete for the same SCO route.
internal val voiceLock = kotlinx.coroutines.sync.Mutex()

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
internal suspend fun <T> withVoiceRoute(
    audio: AudioManager, port: HeadsetPort, rate: Int, duringCall: Boolean,
    block: suspend (AudioRecord, AudioDeviceInfo, AudioDeviceInfo) -> T,
): T {
    val voiceRoutes = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices
        else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
    if (port.profile == Profile.Stereo || voiceRoutes.none { it.matches(port) }) unavailable()
    if (audio.mode != AudioManager.MODE_NORMAL && !(duringCall && audio.mode == AudioManager.MODE_IN_COMMUNICATION)) throw IOException("Завершите разговор или голосовой сеанс и повторите проверку")
    var selectedCommunicationDevice = false
    var startedSco = false
    val oldMode = audio.mode
    try {
        if (oldMode == AudioManager.MODE_NORMAL) audio.mode = AudioManager.MODE_IN_COMMUNICATION
        val output = voiceRoutes.first { it.matches(port) }
        if (Build.VERSION.SDK_INT >= 31) {
            val candidates = audio.availableCommunicationDevices.filter { bluetoothProfile(it.type) == port.profile }
            val paired = candidates.firstOrNull { it.id == port.id } ?: if (port.address == null) candidates.singleOrNull()
                else candidates.singleOrNull { it.headsetAddress() == port.address }
            val device = paired ?: throw IOException("Android не предоставил голосовой маршрут этой гарнитуры")
            if (audio.communicationDevice?.id != device.id) {
                if (!audio.setCommunicationDevice(device)) unavailable()
                selectedCommunicationDevice = true
            }
        } else if (!audio.isBluetoothScoOn) {
            audio.startBluetoothSco()
            startedSco = true
            audio.isBluetoothScoOn = true
        }
        // Some Android audio policies expose the SCO source only after opening the voice link.
        val deadline = SystemClock.elapsedRealtime() + 5000
        fun pairedInput(): AudioDeviceInfo? {
            val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { bluetoothProfile(it.type) == port.profile }
            return inputs.firstOrNull { it.id == port.id } ?: (if (port.address != null)
                inputs.singleOrNull { it.headsetAddress() == port.address }
            else inputs.singleOrNull())
        }
        var input = pairedInput()
        while (input == null) {
            if (SystemClock.elapsedRealtime() >= deadline) unavailable()
            delay(50)
            input = pairedInput()
        }
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) throw IOException("Формат микрофона не поддерживается")
        val recorder = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(minimum, rate / 2)).build()
        try {
            if (!recorder.setPreferredDevice(input)) unavailable()
            recorder.startRecording()
            val until = SystemClock.elapsedRealtime() + 5000
            while (recorder.routedDevice?.id != input.id) {
                if (SystemClock.elapsedRealtime() >= until) unavailable()
                delay(50)
            }
            return block(recorder, input, output)
        } finally {
            recorder.release()
        }
    } finally {
        try {
            if (Build.VERSION.SDK_INT >= 31 && selectedCommunicationDevice) audio.clearCommunicationDevice()
            if (startedSco) {
                audio.isBluetoothScoOn = false
                audio.stopBluetoothSco()
            }
        } finally {
            if (oldMode == AudioManager.MODE_NORMAL && audio.mode == AudioManager.MODE_IN_COMMUNICATION) audio.mode = oldMode
        }
    }
}

internal suspend fun checkMicrophone(audio: AudioManager, port: HeadsetPort): String =
    withVoiceRoute(audio, port, 16000, false) { recorder, input, _ ->
        val buffer = ShortArray(1024)
        var peak = 0
        var received = 0
        val end = SystemClock.elapsedRealtime() + 2500
        while (SystemClock.elapsedRealtime() < end) {
            if (recorder.routedDevice?.id != input.id) unavailable()
            val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
            if (count < 0) throw IOException("Ошибка чтения микрофона")
            for (i in 0 until count) peak = maxOf(peak, abs(buffer[i].toInt()))
            received += count
            delay(25)
        }
        if (recorder.routedDevice?.id != input.id) unavailable()
        if (received == 0) throw IOException("Микрофон не передал данные")
        if (peak == 0) "Микрофон ${port.label} передал тишину. Проверьте отключение микрофона."
        else "Микрофон ${port.label}: есть сигнал, пик ${(20 * log10(peak / 32768.0)).roundToInt()} дБFS"
    }
