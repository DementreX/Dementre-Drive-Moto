package drive.receiver

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.Closeable
import java.nio.ByteBuffer

/** Raw mono AAC-ELD for a single voice stream. Never feed an ELD packet to a PCM track. */
class EldCodec(private val rate: Int, private val frames: Int, private val encode: Boolean) : Closeable {
    companion object {
        const val DEFAULT_FRAMES = 512

        /** MPEG-4 AudioSpecificConfig, escaped object type 39, mono, no SBR or extensions. */
        fun config(rate: Int, frames: Int): ByteArray {
            val index = when (rate) {
                16_000 -> 8
                24_000 -> 6
                48_000 -> 3
                else -> error("Unsupported ELD rate")
            }
            require(frames == 480 || frames == 512)
            val lengthFlag = if (frames == 480) 1 else 0
            return ByteBuffer.allocate(4).putInt((0x7c7 shl 21) or (index shl 17) or
                (1 shl 13) or (lengthFlag shl 12)).array()
        }
    }

    private val asc = config(rate, frames)
    private val info = MediaCodec.BufferInfo()
    private var samples = 0L
    private var verified = false
    private val codec: MediaCodec

    init {
        val mime = MediaFormat.MIMETYPE_AUDIO_AAC
        val format = MediaFormat.createAudioFormat(mime, rate, 1)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectELD)
        if (encode) {
            // Both the C2 and OMX Android 11 encoders default to LC with KEY_AAC_PROFILE alone.
            format.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectELD)
            format.setInteger(MediaFormat.KEY_BIT_RATE, rate * 2)
        } else format.setByteBuffer("csd-0", ByteBuffer.wrap(asc))
        codec = if (encode) MediaCodec.createEncoderByType(mime) else MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, if (encode) MediaCodec.CONFIGURE_FLAG_ENCODE else 0)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    /** A codec may buffer several frames. Only hand off complete packets in the negotiated format. */
    fun process(bytes: ByteArray, emit: (ByteArray) -> Unit) {
        val input = codec.dequeueInputBuffer(3000)
        if (input >= 0) {
            checkNotNull(codec.getInputBuffer(input)).put(bytes)
            codec.queueInputBuffer(input, 0, bytes.size, samples * 1_000_000L / rate, 0)
            samples += frames
        }
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 1000)
            if (output == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && encode) {
                codec.outputFormat.getByteBuffer("csd-0")?.let { checkProfile(it.duplicate()) }
            }
            if (output < 0) continue
            try {
                if (info.size == 0) continue
                val data = checkNotNull(codec.getOutputBuffer(output))
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    if (encode) checkProfile(data)
                    continue
                }
                check(if (encode) verified else info.size == frames * 2)
                emit(ByteArray(info.size).also { data.get(it) })
            } finally {
                codec.releaseOutputBuffer(output, false)
            }
        }
    }

    private fun checkProfile(data: ByteBuffer) {
        // Some Android encoders silently substitute AAC-LC or a different frame length.
        check(data.remaining() >= 3 && data.get() == asc[0] && data.get() == asc[1] &&
            (data.get().toInt() and 0xf0) == (asc[2].toInt() and 0xf0))
        verified = true
    }

    override fun close() = codec.release()
}
