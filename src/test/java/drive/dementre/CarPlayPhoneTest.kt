package drive.dementre

import com.andrerinas.openheadunit.connection.carplaynative.airplay.AudioPacketOpener
import com.andrerinas.openheadunit.connection.carplaynative.airplay.SetupNegotiation
import com.andrerinas.openheadunit.connection.carplaynative.codec.PlistValue
import com.andrerinas.openheadunit.connection.carplaynative.codec.PlistValue.Companion.dict
import com.andrerinas.openheadunit.connection.carplaynative.crypto.CarPlayCrypto
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Csm
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Messages
import drive.receiver.CarPlayPhone
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class CarPlayPhoneTest {
    private var now = 100L
    private val phone = CarPlayPhone { now }
    private val shared = ByteArray(32) { it.toByte() }
    private fun call(status: Int) = phone.status(Iap2Csm.build(Iap2Messages.CALL_STATE_UPDATE) { u8(2, status) })
    private fun stream(kind: String = "telephony", port: Long = 51001, format: Long = 16, frames: Long = 320): SetupNegotiation.Stream.Audio {
        val audio = dict("type" to PlistValue.Integer(100), "audioType" to PlistValue.Text(kind),
            "audioFormat" to PlistValue.Integer(format), "framesPerPacket" to PlistValue.Integer(frames),
            "dataPort" to PlistValue.Integer(port), "streamConnectionID" to PlistValue.Integer(73))
        val streams = SetupNegotiation.parse(dict("streams" to PlistValue.Items(listOf(audio)))) as SetupNegotiation.Request.Streams
        return streams.streams.single() as SetupNegotiation.Stream.Audio
    }

    @After fun reset() {
        phone.close()
        CarPlayPhone.factory = null
    }

    @Test fun onlyAnExplicitDuplexTelephoneStreamCanUseTheMicrophone() {
        CarPlayPhone.factory = CarPlayPhone.VoiceFactory { _, _, _, _ -> error("unexpected microphone") }
        for (invalid in listOf(stream("media"), stream("alert"), stream("speechRecognition"), stream(port = 0),
            stream(port = 70000), stream(format = 32), stream(format = 0), stream(format = 0x4000000),
            stream("media", format = 0x8000000, frames = 480), stream(format = 0x800000))) {
            assertNull(phone.open(invalid, shared) { _, _ -> fail() })
        }
        assertNull(CarPlayPhone.call.value)
    }

    @Test fun aRingingCallDoesNotTransmitAndTeardownClosesTheStream() {
        var closed = false
        lateinit var capture: (ByteArray) -> Unit
        CarPlayPhone.factory = CarPlayPhone.VoiceFactory { rate, frames, eld, send ->
            assertFalse(eld)
            assertEquals(16000, rate)
            assertEquals(320, frames)
            capture = send
            object : CarPlayPhone.Voice {
                override fun play(pcm: ByteArray) = Unit
                override fun close() { closed = true }
            }
        }
        call(2)
        val ringing = requireNotNull(CarPlayPhone.call.value)
        val packets = mutableListOf<ByteArray>()
        phone.open(stream(), shared) { packet, port ->
            assertEquals(51001, port)
            packets += packet
        }
        val frame = ByteArray(640) { (it % 21).toByte() }
        capture(frame)
        assertFalse(ringing.active)
        assertTrue(packets.isEmpty())
        call(1)
        assertEquals(ringing.copy(active = true), CarPlayPhone.call.value)
        capture(frame)
        capture(frame)
        val key = CarPlayCrypto.hkdfSha512(shared, "DataStream-Salt73".toByteArray(),
            "DataStream-Input-Encryption-Key".toByteArray())
        val receiver = AudioPacketOpener(key)
        assertEquals(2, packets.size)
        packets.forEachIndexed { index, packet ->
            val opened = receiver.open(packet) as AudioPacketOpener.Result.Opened
            assertEquals(index, opened.sequence)
            assertEquals(index * 320L, opened.sample)
            AudioPacketOpener.swapS16InPlace(opened.payload)
            assertArrayEquals(frame, opened.payload)
        }
        call(0)
        assertTrue(closed)
        assertNull(CarPlayPhone.call.value)
        capture(frame)
        assertEquals(2, packets.size)
        call(2)
        assertNotEquals(ringing.id, CarPlayPhone.call.value?.id)
        phone.close()
        assertNull(CarPlayPhone.call.value)
    }

    @Test fun modesReturnAudioBeforePlayOnlyWhenThePhoneGaveItUp() {
        fun report(entity: Long) = phone.command(dict("type" to PlistValue.Text("modesChanged"),
            "params" to dict("resources" to PlistValue.Items(listOf(dict("resourceID" to PlistValue.Integer(2),
                "entity" to PlistValue.Integer(entity)))))))
        val media = 0x2a2a2a2cL
        assertNull(phone.beforeHid(media, byteArrayOf(1)))
        report(2)
        assertEquals("changeModes", phone.beforeHid(media, byteArrayOf(1))?.get("type")?.asText)
        assertNull(phone.beforeHid(media, byteArrayOf(2)))
        assertNull(phone.beforeHid(media, byteArrayOf(0)))
        assertNull(phone.beforeHid(media + 1L, byteArrayOf(1)))
        report(1)
        assertNull(phone.beforeHid(media, byteArrayOf(1)))
    }

    @Test fun compressedVoicePreservesEncodedBytesAndAdvancesBySamples() {
        lateinit var capture: (ByteArray) -> Unit
        CarPlayPhone.factory = CarPlayPhone.VoiceFactory { rate, frames, eld, send ->
            assertTrue(eld)
            assertEquals(24000, rate)
            assertEquals(480, frames)
            capture = send
            object : CarPlayPhone.Voice {
                override fun play(pcm: ByteArray) = Unit
                override fun close() = Unit
            }
        }
        val packets = mutableListOf<ByteArray>()
        phone.open(stream(format = 0x0800_0000L, frames = 480), shared) { data, _ -> packets.add(data) }
        val compressed = byteArrayOf(4, 3, 5, 1, 0)
        repeat(2) { capture(compressed) }
        val key = CarPlayCrypto.hkdfSha512(shared, "DataStream-Salt73".toByteArray(),
            "DataStream-Input-Encryption-Key".toByteArray())
        val receiver = AudioPacketOpener(key)
        assertEquals(2, packets.size)
        packets.forEachIndexed { index, packet ->
            val opened = receiver.open(packet) as AudioPacketOpener.Result.Opened
            assertEquals(index * 480L, opened.sample)
            assertArrayEquals(compressed, opened.payload)
        }
    }

    @Test fun statusUpdatesSurviveMediaMetadataWithoutPlaybackFields() {
        fun player(value: Int) = phone.status(Iap2Csm.build(Iap2Messages.NOW_PLAYING_UPDATE) { group(1) { u8(0, value) } })
        player(2)
        assertEquals(false, CarPlayPhone.playback.value?.playing)
        phone.status(Iap2Csm.build(Iap2Messages.NOW_PLAYING_UPDATE) { group(0) { u8(1, 0) } })
        assertEquals(false, CarPlayPhone.playback.value?.playing)
        player(1)
        assertEquals(true, CarPlayPhone.playback.value?.playing)
        phone.close()
        assertNull(CarPlayPhone.playback.value)
    }

    @Test fun audioRequestDoesNotStartPlaybackOrInterruptMusicOrCalls() {
        val commands = mutableListOf<PlistValue.Dict>()
        assertFalse(phone.requestAudio())
        phone.attachAudioControl { commands.add(it) }
        phone.status(Iap2Csm.build(Iap2Messages.NOW_PLAYING_UPDATE) { group(1) { u8(0, 1) } })
        assertFalse(phone.receivingMedia())
        assertTrue(phone.requestAudio())
        assertFalse(phone.requestAudio())
        val command = commands.single()
        assertEquals("changeModes", command["type"]?.asText)
        val params = command["params"] as PlistValue.Dict
        val audio = params["resources"]!!.asItems!!.single() as PlistValue.Dict
        assertEquals(2L, audio["resourceID"]?.asLong)
        assertEquals(2L, audio["transferType"]?.asLong)
        now += 5000
        phone.noteMedia()
        assertTrue(phone.receivingMedia())
        assertFalse(phone.requestAudio())
        now += 3000
        assertFalse(phone.receivingMedia())
        call(2)
        assertFalse(phone.requestAudio())
        call(1)
        assertFalse(phone.requestAudio())
        call(0)
        assertTrue(phone.requestAudio())
        assertEquals(2, commands.size)
    }

    @Test fun recoveryIsBoundToOneLiveEventChannel() {
        phone.attachAudioControl { error("stale session") }
        CarPlayPhone { now }.use { next ->
            next.attachAudioControl { false }
            assertFalse(phone.requestAudio())
            phone.close()
            phone.attachAudioControl { error("late attach") }
            assertSame(next, CarPlayPhone.route.value)
            assertFalse(next.requestAudio())
            next.attachAudioControl { true }
            assertTrue(next.requestAudio())
        }
        assertNull(CarPlayPhone.route.value)
    }
}
