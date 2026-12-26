package drive.dementre

import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    @Test fun comparesNumericComponents() {
        assertEquals(1, compareRelease("v1.10.0", "1.9.9"))
        assertEquals(0, compareRelease("1.0.0", "1.0.0"))
        assertEquals(-1, compareRelease("0.9.9", "1.0.0"))
    }

    @Test fun rejectsUnsupportedTags() {
        assertNull(compareRelease("v2.0.0-beta", "1.0.0"))
        assertNull(compareRelease("latest", "1.0.0"))
    }
}

class ReleaseChannelTest {
    @org.junit.Test fun candidateOrderAndPromotion() {
        assertEquals(1, compareRelease("v1.0.0-rc.10", "1.0.0-rc.2"))
        assertEquals(1, compareRelease("v1.0.0", "1.0.0-rc.10"))
        assertEquals(-1, compareRelease("v1.0.0-rc.3", "1.0.0"))
        assertEquals(0, compareRelease("v1.0.0-rc.3", "1.0.0-rc.3"))
    }

    @org.junit.Test fun stableInstallNeverSwitchesToPrerelease() {
        val stable = AppVersion.parse("1.0.0")!!
        assertNull(eligibleVersion("v2.0.0-rc.1", true, stable))
        assertNull(eligibleVersion("v2.0.0-rc.1", false, stable))
        assertNull(eligibleVersion("v2.0.0", true, stable))
        assertNull(eligibleVersion("v1.0.0", false, stable))
        assertNotNull(eligibleVersion("v1.0.1", false, stable))
    }

    @org.junit.Test fun malformedAndUnsafeTagsAreRejected() {
        for (tag in listOf("v1.2.3-rc.", "v1.2.3-rc.0", "v1.2.3/../../", "v99999999999.0.0", "v1.2.03")) {
            assertNull(AppVersion.parse(tag))
        }
    }
}
