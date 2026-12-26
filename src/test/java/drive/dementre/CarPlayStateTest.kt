package drive.dementre

import android.Manifest
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
import org.junit.Assert.*
import org.junit.Test

class CarPlayStateTest {
    @Test fun connectionIsNotClaimedUntilStreaming() {
        for (phase in listOf(Phase.Idle, Phase.Pairing, Phase.Authenticating, Phase.NetworkUp, Phase.AirPlay)) {
            val label = carPlayStatus(ProjectionState(carPlay = phase, live = true), true)
            assertFalse(label.startsWith("CarPlay по"))
        }
        val streaming = ProjectionState(carPlay = Phase.Streaming, live = true)
        assertEquals("CarPlay по USB", carPlayStatus(streaming, true))
        assertEquals("CarPlay по Wi-Fi", carPlayStatus(streaming.copy(wireless = true), false))
        assertTrue(carPlayStatus(ProjectionState(carPlay = Phase.Ended("USB")), false).contains("USB"))
    }

    @Test fun permissionsFollowTheWirelessAndroidVersion() {
        val old = wirelessPermissions(30)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in old)
        assertFalse(Manifest.permission.BLUETOOTH_CONNECT in old)
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in wirelessPermissions(31))
        val current = wirelessPermissions(35)
        assertTrue(Manifest.permission.NEARBY_WIFI_DEVICES in current)
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in current)
        assertFalse(Manifest.permission.RECORD_AUDIO in current)
    }
}
