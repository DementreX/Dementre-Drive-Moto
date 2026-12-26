package drive.dementre

import org.junit.Assert.*
import org.junit.Test

class GpsSpeedTest {
    @Test fun displaysKmhAndRoundsToTheNearestInteger() {
        assertEquals(0, speedKmh(0f, 0, 0.1f))
        assertEquals(4, speedKmh(1f, 20, null))
        assertEquals(50, speedKmh(13.89f, 400, 0.7f))
        assertEquals(108, speedKmh(30f, 950, 1f))
    }

    @Test fun noReadingIsDifferentFromStandingStill() {
        for (value in listOf(null, -0.5f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(speedKmh(value, 0, null))
        }
        assertNull(speedKmh(12f, -1, null))
        assertNull(speedKmh(12f, MAX_SPEED_AGE_MS, null))
        assertEquals(43, speedKmh(12f, MAX_SPEED_AGE_MS - 1, 0.1f))
    }

    @Test fun rejectsUnreliableSpeedEstimates() {
        for (uncertainty in listOf(-1f, 3.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(speedKmh(15f, 100, uncertainty))
        }
        assertEquals(54, speedKmh(15f, 100, 3f))
    }
}
