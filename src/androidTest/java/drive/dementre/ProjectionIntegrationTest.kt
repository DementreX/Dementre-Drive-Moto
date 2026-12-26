package drive.dementre

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectionIntegrationTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun connectionIntentsResolveToInstalledReceiver() {
        assertEquals(ReceiverInstall.Ready, receiverInstall(context))
        val name = "Телефон & Moto"
        val named = receiverLink("connect", "device_name", name)
        val ip = receiverLink("connect", "ip", "192.168.43.2")
        assertEquals(name, named.data?.getQueryParameter("device_name"))
        assertEquals("192.168.43.2", ip.data?.getQueryParameter("ip"))
        for (intent in listOf(receiverLink("connect"), named, ip, receiverLink("disconnect"))) {
            assertEquals(RECEIVER_PACKAGE, intent.resolveActivity(context.packageManager)?.packageName)
        }
    }

    @Test fun idleReceiverRespondsToDashboardQuery() = runBlocking {
        assertEquals(ReceiverSession.Idle, querySession(context))
    }
}
