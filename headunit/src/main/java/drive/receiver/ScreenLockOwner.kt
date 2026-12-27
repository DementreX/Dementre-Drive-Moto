package drive.receiver

/** The app keeps the Android task during sleep. An explicit exit cancels its reconnect. */
interface ScreenLockOwner {
    val receiverSuspended: Boolean
    fun cancelLockResume()
}
