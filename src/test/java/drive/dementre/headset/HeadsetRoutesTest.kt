package drive.dementre.headset

import org.junit.Assert.*
import org.junit.Test

class HeadsetRoutesTest {
    private val favourite = HeadsetPort(5, "M1-S", Profile.Stereo, "AA:BB:CC:00:00:01")
    private val other = HeadsetPort(7, "M1-S", Profile.Stereo, "AA:BB:CC:00:00:02")

    @Test fun reconnectUsesAddressAndProfileEvenWithNewAndroidIdOrName() {
        val back = favourite.copy(id = 123, label = "FODSPORTS")
        assertEquals(back, selectedPort(listOf(other, back), favourite.key))
        assertNull(selectedPort(listOf(favourite.copy(profile = Profile.HandsFree)), favourite.key))
    }
    @Test fun duplicateNamesDoNotRedirectToAnotherRider() {
        assertNull(selectedPort(listOf(other), favourite.key))
        assertNull(selectedPort(listOf(other, favourite), null))
        assertEquals(other, selectedPort(listOf(other), null))
    }
    @Test fun treatsRedactedAndMissingAddressesAsTemporary() {
        for (address in listOf(null, "", "02:00:00:00:00:00", "00:00:00:00:00:00", "M1-S")) {
            assertNull(stableAddress(address))
        }
        assertEquals("AA:BB:CC:00:00:01", stableAddress("aa:bb:cc:00:00:01"))
        val temporary = favourite.copy(address = null)
        assertNull(selectedPort(listOf(temporary.copy(id = 9)), temporary.key))
    }
}
