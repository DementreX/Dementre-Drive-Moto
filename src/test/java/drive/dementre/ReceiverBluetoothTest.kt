package drive.dementre

import com.andrerinas.openheadunit.utils.BluetoothAddressSeedPolicy
import org.junit.Assert.*
import org.junit.Test

class ReceiverBluetoothTest {
    private val adapter = "12:34:56:78:9A:BC"
    private val manual = "AB:CD:EF:22:33:44"

    @Test fun resolvesTheLocalRadioWhenNoAddressWasEntered() {
        for (raw in listOf(" 12-34-56-78-9a-bc ", "123456789abc", adapter)) {
            val status = resolveReceiverBluetooth(RadioStatus.ON, "", raw)
            assertEquals(adapter, status.address)
            assertTrue(status.detected)
        }
    }

    @Test fun neverReportsHiddenOrInvalidAddressesAsDetected() {
        for (raw in listOf(null, "", "02:00:00:00:00:00", "000000000000", "ff-ff-ff-ff-ff-ff",
            "arbitrary", "00:00:00:00:00", BluetoothAddressSeedPolicy.LEGACY_DEFAULT)) {
            val status = resolveReceiverBluetooth(RadioStatus.ON, raw, raw)
            assertNull(status.address)
            assertFalse(status.detected)
            assertEquals(adapter, resolveReceiverBluetooth(RadioStatus.ON, raw, adapter).address)
        }
    }

    @Test fun preservesManualCorrectionAndSavedAddresses() {
        val corrected = resolveReceiverBluetooth(RadioStatus.ON, manual.lowercase(), adapter)
        assertEquals(manual, corrected.address)
        assertFalse(corrected.detected)
        assertEquals(adapter, resolveReceiverBluetooth(RadioStatus.ON, adapter, null).address)
        assertTrue(resolveReceiverBluetooth(RadioStatus.ON, adapter, adapter).detected)
    }

    @Test fun staleResultsCannotBeReadAsTheCurrentRadio() {
        for (radio in RadioStatus.entries.filter { it != RadioStatus.ON }) {
            assertNull(resolveReceiverBluetooth(radio, null, adapter).address)
            val saved = resolveReceiverBluetooth(radio, manual, adapter)
            assertEquals(manual, saved.address)
            assertFalse(saved.detected)
        }
    }
}
