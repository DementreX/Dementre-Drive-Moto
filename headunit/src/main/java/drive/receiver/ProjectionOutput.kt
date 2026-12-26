package drive.receiver

import android.media.AudioTrack

/** Per-track routing registration. The mixer releases it before releasing the AudioTrack. */
object ProjectionOutput {
    @Volatile var bind: ((AudioTrack) -> AutoCloseable?)? = null
}
