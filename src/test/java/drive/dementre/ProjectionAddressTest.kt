package drive.dementre

import org.junit.Assert.*
import org.junit.Test

class ProjectionAddressTest {
    @Test fun acceptsLocalAndLoopbackServers() {
        for (ip in listOf("127.0.0.1", " 192.168.43.1 ")) assertTrue(validPhoneAddress(ip))
    }
    @Test fun rejectsIncompleteAddressesAndUriArguments() {
        for (ip in listOf("", "192.168.1", "127.0.0.256", "0.0.0.1&mac=ab", "::1", "host")) {
            assertFalse(validPhoneAddress(ip))
        }
    }
}
