package drive.dementre

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.connection.carplaybox.AudioDecoderBoxSink
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayAudioRouting
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import drive.receiver.EldCodec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CarPlayCodecTest {
    @Test fun wifiAndUsbOpenMediaTracksWithAndroidAutoAudioOff() {
        val settings = App.provide(InstrumentationRegistry.getInstrumentation().targetContext).settings
        val previous = settings.enableAudioSink
        val decoder = AudioDecoder()
        val channel = Channel.ID_AUD
        val sink = AudioDecoderBoxSink(decoder, settings, nativeCarPlay = true)
        try {
            settings.enableAudioSink = false
            for (bits in listOf(0x40_0000L, 0x80_0000L, 0x8000L)) {
                sink.open()
                val format = requireNotNull(AirPlayAudioRouting.formatFor(bits).sinkFormat)
                sink.configure(channel, format)
                assertEquals(format.isAac, decoder.sinkCodecFor(channel)?.isAac)
                assertNotNull(decoder.getTrack(channel))
                assertFalse(settings.enableAudioSink)
                sink.close()
                assertNull(decoder.getTrack(channel))
            }
        } finally {
            sink.close()
            settings.enableAudioSink = previous
        }
    }

    @Test fun androidVoiceCodecRoundTripWithoutOpeningTheMicrophone() {
        for (rate in listOf(16_000, 24_000)) {
            val packets = mutableListOf<ByteArray>()
            EldCodec(rate, 512, true).use { encoder ->
                repeat(32) { encoder.process(ByteArray(1024)) { packets.add(it) } }
            }
            assertTrue("No ELD packets at $rate Hz", packets.isNotEmpty())
            var decoded = 0
            EldCodec(rate, 512, false).use { decoder ->
                packets.forEach { packet ->
                    decoder.process(packet) {
                        assertEquals(1024, it.size)
                        decoded++
                    }
                }
            }
            assertTrue("No decoded PCM at $rate Hz", decoded > 0)
        }
    }
}
