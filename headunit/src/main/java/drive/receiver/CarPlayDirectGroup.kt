package drive.receiver

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.andrerinas.openheadunit.utils.AppLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

/** One Wi-Fi Direct channel per bring-up. Android may finish createGroup after the task is gone. */
class CarPlayDirectGroup(private val driver: Driver) {
    class Network(val name: String, val passphrase: String?)

    interface Driver {
        fun read(callback: (Network?) -> Unit)
        fun create(callback: (Boolean) -> Unit)
        fun remove(callback: (Boolean) -> Unit)
        fun later(delayMs: Long, action: () -> Unit)
        fun close()
    }

    @Volatile private var ready = CountDownLatch(0)
    private val released = CompletableDeferred<Unit>()
    private var closing = false
    private var creating = false
    private var owned = false
    private var ownedName: String? = null
    @Volatile var network: Network? = null
        private set

    @Synchronized fun start() {
        if (closing || ready.count != 0L) return
        ready = CountDownLatch(1)
        driver.read(::initialGroup)
    }

    /** Called on the wireless worker only. Stop unblocks it even if Android doesn't answer. */
    fun awaitReady() = ready.await(5, TimeUnit.SECONDS)

    @Synchronized private fun initialGroup(existing: Network?) {
        if (closing) return
        if (existing != null) {
            // Borrow an existing group without taking ownership of another app's network.
            owned = owned && existing.name == ownedName
            network = existing
            ready.countDown()
        } else {
            network = null
            ownedName = null
            creating = true
            driver.create(::created)
        }
    }

    @Synchronized private fun created(success: Boolean) {
        if (released.isCompleted) return
        creating = false
        owned = success
        if (closing) releaseGroup(0) else readNetwork(if (success) 12 else 0)
    }

    @Synchronized private fun readNetwork(remaining: Int) {
        if (closing) return
        driver.read { group ->
            synchronized(this) {
                if (closing) return@read
                if (group == null && remaining > 0) {
                    driver.later(250) { readNetwork(remaining - 1) }
                } else {
                    network = group
                    if (owned) ownedName = group?.name
                    ready.countDown()
                }
            }
        }
    }

    @Synchronized fun stop(): Deferred<Unit> {
        if (closing) return released
        closing = true
        network = null
        ready.countDown()
        if (creating || owned) driver.later(3500) { finish() }
        if (!creating) releaseGroup(0)
        return released
    }

    @Synchronized private fun releaseGroup(attempt: Int) {
        if (released.isCompleted) return
        if (!owned) return finish()
        driver.read { group ->
            synchronized(this) {
                if (released.isCompleted) return@read
                // A user may already have switched to another group while Android was busy.
                if (ownedName != null && group?.name != ownedName) return@read finish()
                if (group == null && attempt < 3) {
                    driver.later(250) { releaseGroup(attempt + 1) }
                    return@read
                }
                driver.remove { removed ->
                    if (removed || attempt >= 3) finish()
                    else driver.later(250L * (attempt + 1)) { releaseGroup(attempt + 1) }
                }
            }
        }
    }

    @Synchronized private fun finish() {
        if (released.isCompleted) return
        try { driver.close() } finally { released.complete(Unit) }
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun open(context: Context): CarPlayDirectGroup? {
            val manager = context.getSystemService(WifiP2pManager::class.java) ?: return null
            val handler = Handler(Looper.getMainLooper())
            val channel = manager.initialize(context, handler.looper, null) ?: return null
            return CarPlayDirectGroup(object : Driver {
                override fun read(callback: (Network?) -> Unit) {
                    try {
                        manager.requestGroupInfo(channel) { group ->
                            callback(group?.takeUnless { it.networkName.isNullOrEmpty() }?.let {
                                Network(it.networkName, it.passphrase)
                            })
                        }
                    } catch (_: RuntimeException) { callback(null) }
                }

                private fun listener(callback: (Boolean) -> Unit) = object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = callback(true)
                    override fun onFailure(reason: Int) {
                        AppLog.w("CarPlayWireless: Wi-Fi Direct operation failed ($reason)")
                        callback(false)
                    }
                }

                override fun create(callback: (Boolean) -> Unit) {
                    try { manager.createGroup(channel, listener(callback)) }
                    catch (_: RuntimeException) { callback(false) }
                }

                override fun remove(callback: (Boolean) -> Unit) {
                    try { manager.removeGroup(channel, listener(callback)) }
                    catch (_: RuntimeException) { callback(false) }
                }

                override fun later(delayMs: Long, action: () -> Unit) {
                    handler.postDelayed(action, delayMs)
                }

                override fun close() {
                    if (Build.VERSION.SDK_INT >= 27) runCatching { channel.close() }
                }
            })
        }
    }
}
