package drive.dementre

import drive.dementre.LockSession.Action
import drive.dementre.LockSession.Mode
import org.junit.Assert.*
import org.junit.Test

class LockSessionTest {
    private val session = LockSession(42, 3, Mode.WIFI)
    private fun next(
        draining: Boolean = false, on: Boolean = true, unlocked: Boolean = true, task: Int? = 42,
        projection: Boolean = false, stopping: Boolean = true, visible: Boolean = false
    ) = session.next(draining, on, unlocked, task, projection, stopping, visible)

    @Test fun activeTransportWinsOverAnIdleListener() {
        assertEquals(Mode.WIFI, LockSession.capture(true, true, false, false, false))
        assertEquals(Mode.USB, LockSession.capture(false, true, false, true, false))
        assertEquals(Mode.WIFI, LockSession.capture(false, true, false, false, false))
    }

    @Test fun noReconnectAfterManualStopOrWhenOnlyTheDashboardWasOpen() {
        assertEquals(Mode.PANEL, LockSession.capture(false, false, false, false, false))
        assertEquals(Mode.PANEL, LockSession.capture(true, true, true, false, false))
        assertEquals(Mode.PANEL, LockSession.capture(false, false, false, true, true))
    }

    @Test fun onlyStoppedTaskCanExitAndOnlyAfterServiceAndNetworkShutdown() {
        assertEquals(Action.WAIT, next(on = false, draining = true))
        assertEquals(Action.WAIT, next(on = false, visible = true))
        assertEquals(Action.EXIT_PROCESS, next(on = false, unlocked = false))
        assertEquals(Action.WAIT, next(on = false, stopping = false))
    }

    @Test fun lightingTheLockScreenDoesNotStartCarPlay() {
        assertEquals(Action.WAIT, next(unlocked = false))
        assertEquals(Action.WAIT, next(task = null))
        assertEquals(Action.WAIT, next(unlocked = false, stopping = false, projection = true))
        assertEquals(Action.RESUME, next(stopping = false))
    }

    @Test fun quickUnlockWaitsForPreviousSessionAndNeverKillsTheUnlockedTask() {
        assertEquals(Action.WAIT, next(draining = true))
        assertEquals(Action.RETURN_TO_PANEL, next(projection = true))
        assertEquals(Action.RESUME, next())
    }

    @Test fun aNewTaskCannotReviveAnAbandonedSession() {
        assertEquals(Action.CANCEL, next(task = 43, stopping = false))
    }
}
