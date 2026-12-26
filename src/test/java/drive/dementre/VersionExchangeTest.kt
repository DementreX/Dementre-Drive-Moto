package drive.dementre

import java.io.*
import java.net.*
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Test

class VersionExchangeTest {
    @Test fun exchangesVersionWithLocalServer() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 3000
            val peer = FutureTask {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val request = ByteArray(10)
                    DataInputStream(socket.getInputStream()).readFully(request)
                    assertArrayEquals(byteArrayOf(0,3,0,6,0,1,0,1,0,1), request)
                    socket.getOutputStream().write(byteArrayOf(0,3,0,8,0,2,0,1,0,6,0,0))
                }
            }
            Thread(peer).start()
            Socket(server.inetAddress, server.localPort).use { client ->
                client.soTimeout = 3000
                assertEquals(1 to 6, exchangeVersion(client.getInputStream(), client.getOutputStream()))
            }
            peer.get()
        }
    }

    @Test(expected = IOException::class) fun rejectsTruncatedResponse() {
        exchangeVersion(byteArrayOf(0,3,0,8).inputStream(), ByteArrayOutputStream())
    }
}
