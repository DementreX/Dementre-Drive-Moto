package drive.dementre

import drive.receiver.CarPlayDirectGroup
import drive.receiver.CarPlayDirectGroup.Network
import org.junit.Assert.*
import org.junit.Test

class CarPlayDirectGroupTest {
    private val group = Network("DIRECT-test", null)
    private val driver = FakeDriver()
    private val receiver = CarPlayDirectGroup(driver)

    private class FakeDriver : CarPlayDirectGroup.Driver {
        var current: Network? = null
        var creating: ((Boolean) -> Unit)? = null
        var removing: ((Boolean) -> Unit)? = null
        var holdRead = false
        var pending: ((Network?) -> Unit)? = null
        val timers = mutableListOf<Pair<Long, () -> Unit>>()
        var removals = 0
        var closes = 0
        override fun read(callback: (Network?) -> Unit) {
            if (holdRead) pending = callback else callback(current)
        }
        override fun create(callback: (Boolean) -> Unit) { creating = callback }
        override fun remove(callback: (Boolean) -> Unit) { removals++; removing = callback }
        override fun later(delayMs: Long, action: () -> Unit) { timers.add(delayMs to action) }
        override fun close() { closes++ }
        fun nextTimer() {
            val next = timers.minBy { it.first }
            timers.remove(next)
            next.second()
        }
    }

    private fun createGroup() {
        receiver.start()
        driver.current = group
        requireNotNull(driver.creating)(true)
        assertSame(group, receiver.network)
    }

    @Test fun ownedGroupIsRemovedOnceAndTheServiceCanWaitForAndroid() {
        createGroup()
        val done = receiver.stop()
        assertNull(receiver.network)
        assertFalse(done.isCompleted)
        assertSame(done, receiver.stop())
        assertEquals(1, driver.removals)
        requireNotNull(driver.removing)(true)
        assertTrue(done.isCompleted)
        driver.nextTimer()
        assertEquals(1, driver.closes)
    }

    @Test fun exitDuringInitialLookupDoesNotCreateAnotherGroup() {
        driver.holdRead = true
        receiver.start()
        assertTrue(receiver.stop().isCompleted)
        requireNotNull(driver.pending)(null)
        receiver.start()
        assertNull(driver.creating)
        assertEquals(0, driver.removals)
        assertEquals(1, driver.closes)
    }

    @Test fun lateCreateAfterExitIsRemovedWithoutRestoringCredentials() {
        receiver.start()
        val done = receiver.stop()
        assertTrue(receiver.awaitReady())
        assertFalse(done.isCompleted)
        driver.current = group
        requireNotNull(driver.creating)(true)
        assertNull(receiver.network)
        assertEquals(1, driver.removals)
        requireNotNull(driver.removing)(true)
        assertTrue(done.isCompleted)
    }

    @Test fun groupOwnedByAnotherAppIsNotRemoved() {
        driver.current = group
        receiver.start()
        assertSame(group, receiver.network)
        assertTrue(receiver.stop().isCompleted)
        assertEquals(0, driver.removals)
        assertEquals(1, driver.closes)
    }

    @Test fun failedCreationNeverClaimsAnExternalGroup() {
        receiver.start()
        driver.current = group
        requireNotNull(driver.creating)(false)
        assertTrue(receiver.stop().isCompleted)
        assertEquals(0, driver.removals)
    }

    @Test fun busyAndroidRetriesRemovalAndReleasesChannel() {
        createGroup()
        val done = receiver.stop()
        requireNotNull(driver.removing)(false)
        driver.nextTimer()
        assertEquals(2, driver.removals)
        requireNotNull(driver.removing)(true)
        assertTrue(done.isCompleted)
        assertEquals(1, driver.closes)
    }

    @Test fun retryDoesNotDisconnectAReplacementGroup() {
        createGroup()
        val done = receiver.stop()
        requireNotNull(driver.removing)(false)
        driver.current = Network("DIRECT-external", null)
        driver.nextTimer()
        assertTrue(done.isCompleted)
        assertEquals(1, driver.removals)
    }

    @Test fun missingCallbackHasABoundedWait() {
        createGroup()
        val done = receiver.stop()
        assertFalse(done.isCompleted)
        driver.nextTimer()
        assertTrue(done.isCompleted)
        assertEquals(1, driver.closes)
        requireNotNull(driver.removing)(true)
        assertEquals(1, driver.closes)
    }
}
