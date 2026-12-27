package drive.receiver

import android.content.Intent
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import com.andrerinas.openheadunit.connection.carplaynative.airplay.CarPlayHidInput
import com.andrerinas.openheadunit.input.InputAction
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One route for Android's AVRCP callbacks, projection window and dashboard. Runs on Main. */
class CarPlayMediaControls(
    private val current: () -> Link?,
    private val mode: () -> MediaKeyRoutingPolicy.Mode = { MediaKeyRoutingPolicy.Mode.ALWAYS },
    private val bindings: () -> Map<Int, InputAction> = { emptyMap() },
    private val audioOnReceiver: () -> Boolean = { true },
    private val competingLink: () -> Boolean? = { null },
    private val learning: () -> Boolean = { false },
) {
    data class Link(val wireless: Boolean, val generation: Int, val send: (Long, ByteArray) -> Boolean)
    data class Status(val key: Int, val accepted: Boolean, val count: Int)

    private val _status = MutableStateFlow<Status?>(null)
    val status = _status.asStateFlow()
    private var active: Link? = null
    private var lastKey = 0
    private var lastDown = 0L
    private var playback: Job? = null
    @Volatile private var lastAudio = 0L

    /** Called only for primary audio. Navigation prompts must not change the play/pause button. */
    fun noteAudio() { lastAudio = SystemClock.elapsedRealtime() }

    fun sync(scope: CoroutineScope, publish: (Boolean?) -> Unit) {
        val link = current()
        if (link == active) return
        reset()
        active = link
        if (link == null) {
            publish(null)
            return
        }
        playback = scope.launch {
            var previous: Boolean? = null
            while (active == link) {
                val stamp = lastAudio
                val playing = stamp != 0L && SystemClock.elapsedRealtime() - stamp < 1500L
                if (previous != playing) publish(playing)
                previous = playing
                delay(500L)
            }
        }
    }

    fun reset() {
        playback?.cancel()
        playback = null
        active = null
        lastAudio = 0L
        lastDown = 0L
        _status.value = null
    }

    /** Only change the service's existing session while native projection owns it. */
    fun publish(session: MediaSessionCompat, playing: Boolean?) {
        if (playing == null) {
            session.isActive = false
            session.setPlaybackState(null)
            session.setMetadata(null)
            return
        }
        if (!session.isActive) session.isActive = true
        session.setMetadata(MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "CarPlay").build())
        session.setPlaybackState(PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)
            .setState(if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, if (playing) 1f else 0f)
            .build())
    }

    fun button(event: KeyEvent, fromSession: Boolean = false): Boolean {
        val code = event.keyCode
        // HEADSETHOOK is also a telephone key. Only translate it on Android's media route.
        if (code == KeyEvent.KEYCODE_HEADSETHOOK && !fromSession) return false
        if (canonical(code) == null || learning()) return false
        val link = current() ?: return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return true
        // Some firmwares deliver the same physical edge via both the window and the session.
        if (event.downTime > 0 && lastDown == event.downTime && lastKey == code && link == active) return true
        lastDown = event.downTime
        lastKey = code
        return send(link, code)
    }

    fun click(code: Int): Boolean {
        if (learning() || canonical(code) == null) return false
        return send(current() ?: return false, code)
    }

    private fun send(link: Link, code: Int): Boolean {
        val map = bindings()
        val key = if (map[code]?.let { it != InputAction.None } == true) code else canonical(code) ?: return false
        val routing = mode()
        // A2DP can be an output to a helmet. It only competes with the projection
        // when media is playing over a separate phone link instead of through CarPlay.
        val btLink = if (routing == MediaKeyRoutingPolicy.Mode.AUTO && !audioOnReceiver()) competingLink() else null
        val down = CarPlayHidInput.reportForKey(key, true, routing, btLink, map) ?: return false
        val up = CarPlayHidInput.reportForKey(key, false, routing, btLink, map) ?: return false
        // Never retry on another phone, or fall back to a local player on a closed event channel.
        val queued = link.send(down.uid, down.bytes) && current() == link && link.send(up.uid, up.bytes)
        _status.value = Status(code, queued, (_status.value?.count ?: 0) + 1)
        return true
    }

    private fun canonical(code: Int): Int? = when (code) {
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> code
        KeyEvent.KEYCODE_MEDIA_STOP -> KeyEvent.KEYCODE_MEDIA_PAUSE
        KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> KeyEvent.KEYCODE_MEDIA_NEXT
        KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        KeyEvent.KEYCODE_HEADSETHOOK -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        else -> null
    }
}

/** Keep the receiver's existing key-learning and Android Auto paths when native CarPlay is idle. */
open class CarPlayMediaCallback(
    private val controls: CarPlayMediaControls,
    private val otherTransport: (Int) -> Unit,
) : MediaSessionCompat.Callback() {
    final override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
        val event = mediaButtonEvent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) }
        if (event != null && controls.button(event, fromSession = true)) return true
        return otherButton(mediaButtonEvent)
    }

    protected open fun otherButton(event: Intent?): Boolean = super.onMediaButtonEvent(event)

    private fun transport(key: Int) {
        if (!controls.click(key)) otherTransport(key)
    }

    override fun onPlay() = transport(KeyEvent.KEYCODE_MEDIA_PLAY)
    override fun onPause() = transport(KeyEvent.KEYCODE_MEDIA_PAUSE)
    override fun onSkipToNext() = transport(KeyEvent.KEYCODE_MEDIA_NEXT)
    override fun onSkipToPrevious() = transport(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    override fun onStop() = transport(KeyEvent.KEYCODE_MEDIA_STOP)
}
