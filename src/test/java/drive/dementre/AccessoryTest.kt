package drive.dementre

import org.junit.Assert.*
import org.junit.Test

class AccessoryTest {
    @Test fun startsOnlyAfterCompleteDescriptors() {
        val calls = mutableListOf<Int>()
        assertTrue(startAccessory { request, index, data ->
            if (request == 52) {
                assertEquals(calls.size, index)
                assertEquals(0, data.last().toInt())
            }
            calls.add(request)
            data.size
        })
        assertEquals(listOf(52, 52, 52, 52, 53), calls)
    }

    @Test fun stopsOnShortTransfer() {
        var count = 0
        assertFalse(startAccessory { _, _, data -> count++; data.size - 1 })
        assertEquals(1, count)
    }

    @Test fun excludesAudioOnlyDevices() {
        assertTrue(isAccessory(0x18d1, 0x2d01))
        assertFalse(isAccessory(0x18d1, 0x2d02))
        assertFalse(isAccessory(1, 0x2d00))
    }
}
