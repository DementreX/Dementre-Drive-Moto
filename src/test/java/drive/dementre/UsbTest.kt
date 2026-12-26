package drive.dementre

import org.junit.Assert.*
import org.junit.Test

class UsbTest {
    @Test fun readsLittleEndianUnsignedVersion() {
        assertEquals(2, accessoryVersion(byteArrayOf(2, 0), 2))
        assertEquals(511, accessoryVersion(byteArrayOf(-1, 1), 2))
    }
    @Test fun rejectsFailedOrIncompleteTransfers() {
        for (size in listOf(-1, 0, 1)) assertNull(accessoryVersion(byteArrayOf(2, 0), size))
        assertNull(accessoryVersion(byteArrayOf(0, 0), 2))
    }
}
