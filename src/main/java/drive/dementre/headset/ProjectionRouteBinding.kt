package drive.dementre.headset

import android.content.Context
import android.content.SharedPreferences
import android.media.*
import android.os.Handler
import android.os.Looper

/** One registration per receiver output. Keep an explicitly selected helmet muted until routed. */
internal class ProjectionRouteBinding private constructor(context: Context, private val track: AudioTrack) :
    AudioDeviceCallback(), SharedPreferences.OnSharedPreferenceChangeListener,
    AudioRouting.OnRoutingChangedListener, AutoCloseable {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences("headset-routes", Context.MODE_PRIVATE)
    private var closed = false
    private var pinned = false
    private var targetId: Int? = null

    @Synchronized private fun refresh() {
        if (closed) return
        val key = prefs.getString("media", null) ?: transientMedia
        if (key == null && !pinned) return // Normal Android media routing.
        val output = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).singleOrNull {
            val profile = bluetoothProfile(it.type)
            profile != null && profile != Profile.HandsFree &&
                HeadsetPort(it.id, "", profile, it.headsetAddress()).key == key
        }
        pinned = key != null
        targetId = output?.id
        if (pinned) track.setVolume(0f)
        if (!track.setPreferredDevice(output)) targetId = null
        onRoutingChanged(track)
    }

    @Synchronized override fun onRoutingChanged(router: AudioRouting) {
        if (closed) return
        if (pinned) {
            val routed = track.routedDevice
            track.setVolume(if (routed != null && routed.id == targetId) 1f else 0f)
        } else track.setVolume(1f)
    }

    override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = refresh()
    override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = refresh()
    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        if (key == "media" || key == "mediaChange") refresh()
    }

    @Synchronized override fun close() {
        closed = true
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        audio.unregisterAudioDeviceCallback(this)
        track.removeOnRoutingChangedListener(this)
    }

    companion object {
        // Port IDs are only valid for this process and connection.
        @Volatile var transientMedia: String? = null
        fun attach(context: Context, track: AudioTrack): AutoCloseable {
            val handler = Handler(Looper.getMainLooper())
            return ProjectionRouteBinding(context, track).apply {
                refresh()
                prefs.registerOnSharedPreferenceChangeListener(this)
                track.addOnRoutingChangedListener(this, handler)
                audio.registerAudioDeviceCallback(this, handler)
            }
        }
    }
}
