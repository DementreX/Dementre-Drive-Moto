package drive.dementre

import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeInfo
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeProduct
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayAudioRouting
import com.andrerinas.openheadunit.connection.carplaynative.airplay.InfoPlist
import com.andrerinas.openheadunit.connection.carplaynative.codec.BinaryPlist
import com.andrerinas.openheadunit.connection.carplaynative.codec.PlistValue
import drive.receiver.EldCodec
import org.junit.Assert.*
import org.junit.Test

class CarPlayAudioTest {
    private fun info(wireless: Boolean): PlistValue.Dict {
        val product = CarPlayNativeProduct("Drive", "Moto", "Dementre", "1", "1")
        val config = CarPlayNativeInfo.config(product, "00:11:22:33:44:55", 1280, 720, 240, wireless = wireless)
        return BinaryPlist.decode(InfoPlist.encode(config)) as PlistValue.Dict
    }

    private fun PlistValue.Dict.entry(list: String, type: Long, name: String) =
        requireNotNull(get(list)?.asItems).filterIsInstance<PlistValue.Dict>().single {
            it["type"]?.asLong == type && it["audioType"]?.asText == name
        }

    @Test fun wifiOffersTheCompleteRc10AudioProfile() {
        val reply = info(true)
        assertEquals(InfoPlist.WIRELESS_FEATURES, reply["features"]?.asLong)
        val media = reply.entry("audioFormats", 102, "media")
        assertEquals(0xC0_0000L, media["audioOutputFormats"]?.asLong)
        assertNull(media["audioInputFormats"])
        assertEquals(80_000L, reply.entry("audioLatencies", 102, "media")["outputLatencyMicros"]?.asLong)
        val voice = reply.entry("audioFormats", 100, "telephony")
        assertEquals(0x0C00_0054L, voice["audioOutputFormats"]?.asLong)
        assertEquals(0x0C00_0054L, voice["audioInputFormats"]?.asLong)
    }

    @Test fun usbOffersStereoMusicAndMonoVoice() {
        val reply = info(false)
        assertEquals(InfoPlist.FEATURES, reply["features"]?.asLong)
        val media = reply.entry("audioFormats", 100, "media")
        assertEquals(0x8000L, media["audioOutputFormats"]?.asLong)
        assertNull(media["audioInputFormats"])
        val voice = reply.entry("audioFormats", 100, "telephony")
        assertEquals(0x4154L, voice["audioOutputFormats"]?.asLong)
        assertEquals(0x4154L, voice["audioInputFormats"]?.asLong)
    }

    @Test fun voiceFramesStaySeparateFromTheStereoAacDecoder() {
        for ((bits, rate) in listOf(0x0400_0000L to 16000, 0x0800_0000L to 24000, 0x1_0000_0000L to 48000)) {
            val format = AirPlayAudioRouting.formatFor(bits)
            assertEquals(AirPlayAudioRouting.Codec.AAC_ELD, format.codec)
            assertEquals(1, format.channels)
            assertEquals(rate, format.sampleRate)
        }
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0xf0.toByte(), 0x30, 0), EldCodec.config(16000, 480))
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0xec.toByte(), 0x20, 0), EldCodec.config(24000, 512))
        for (bits in listOf(0x40_0000L, 0x80_0000L)) {
            val format = AirPlayAudioRouting.formatFor(bits)
            assertEquals(AirPlayAudioRouting.Codec.AAC_LC, format.codec)
            assertTrue(requireNotNull(format.sinkFormat).isAac)
            assertEquals(2, format.channels)
        }
    }
}
