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
