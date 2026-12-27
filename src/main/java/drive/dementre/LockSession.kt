package drive.dementre

/** A resume belongs to the task that was open at lock time, for this boot only. */
internal data class LockSession(val task: Int, val boot: Int, val mode: Mode) {
    enum class Mode { PANEL, WIFI, USB }
    enum class Action { WAIT, EXIT_PROCESS, CANCEL, RETURN_TO_PANEL, RESUME }

    fun next(
        busy: Boolean, interactive: Boolean, unlocked: Boolean, resumedTask: Int?,
        projection: Boolean, stoppingProcess: Boolean, hasVisibleWindow: Boolean
    ): Action = when {
        busy -> Action.WAIT
        !interactive && stoppingProcess && !hasVisibleWindow -> Action.EXIT_PROCESS
        !interactive || !unlocked || resumedTask == null -> Action.WAIT
        resumedTask != task -> Action.CANCEL
        projection -> Action.RETURN_TO_PANEL
        else -> Action.RESUME
    }

    companion object {
        fun capture(
            wifiLive: Boolean, wifiListening: Boolean, wifiStopped: Boolean,
            usbActive: Boolean, usbStopped: Boolean
        ): Mode = when {
            wifiLive && !wifiStopped -> Mode.WIFI
            usbActive && !usbStopped -> Mode.USB
            wifiListening && !wifiStopped -> Mode.WIFI
            else -> Mode.PANEL
        }
    }
}
