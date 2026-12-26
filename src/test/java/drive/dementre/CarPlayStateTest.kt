package drive.dementre

import android.Manifest
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
import org.junit.Assert.*
import org.junit.Test

class CarPlayStateTest {
    private val receiver = OpenHeadunitCarPlay

    @Test fun noWaitingOrDiscoveryClaimUntilSetupIsComplete() {
        for (plugged in listOf(false, true)) {
            val idle = receiver.describe(Phase.Idle, plugged = plugged)
            assertEquals("Для CarPlay нужна Apple MFi Identity", idle.status(receiver.missingIdentity))
            assertTrue(idle.status(CarPlaySetup.Checking).startsWith("Проверка настроек"))
            assertTrue(idle.status(receiver.unusableIdentity).startsWith("Не удалось проверить"))
        }
        assertEquals("CarPlay готов к запуску", receiver.describe(Phase.Idle).status(CarPlaySetup.Ready))
        val streaming = receiver.describe(Phase.Streaming, live = true, wireless = true)
        assertEquals("CarPlay по Wi-Fi", streaming.status(CarPlaySetup.Checking))
    }

    @Test fun setupMessageComesFromTheSelectedReceiver() {
        val blocked = CarPlaySetup.Blocked("Приёмник недоступен", "Обратитесь в поддержку")
        val session = CarPlaySession("Готов")
        assertEquals(blocked.title, session.status(blocked))
        assertEquals("Готов", session.status(CarPlaySetup.Ready))
        assertEquals("Поиск", session.copy(title = "Поиск", listening = true).status(CarPlaySetup.Checking))
    }

    @Test fun connectionIsNotClaimedUntilStreaming() {
        for (phase in listOf(Phase.Idle, Phase.Pairing, Phase.Authenticating, Phase.NetworkUp, Phase.AirPlay)) {
            val label = receiver.describe(phase, live = true, plugged = true).status(CarPlaySetup.Ready)
            assertFalse(label.startsWith("CarPlay по"))
        }
        assertEquals("CarPlay по USB", receiver.describe(Phase.Streaming, live = true).title)
        assertEquals("CarPlay по Wi-Fi", receiver.describe(Phase.Streaming, live = true, wireless = true).title)
        assertTrue(receiver.describe(Phase.Ended("USB")).title.contains("USB"))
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
