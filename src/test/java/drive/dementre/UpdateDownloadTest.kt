package drive.dementre

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class UpdateDownloadTest {
    @get:Rule val folder = TemporaryFolder()
    private val release = ReleaseApk("v1.0.0-rc.10", 8L, "ab".repeat(32))
    private class Response(val status: Int, val data: String, val range: String? = null,
                           val size: Long = data.length.toLong()) : HttpURLConnection(URL("https://github.com")) {
        var closed = false
        override fun connect() {}
        override fun usingProxy() = false
        override fun disconnect() { closed = true }
        override fun getResponseCode() = status
        override fun getContentLengthLong() = size
        override fun getContentType() = "application/octet-stream"
        override fun getHeaderField(name: String?) = if (name == "Content-Range") range else null
        override fun getInputStream() = ByteArrayInputStream(data.toByteArray())
    }

    @Test fun connectionCutResumesOnMirrorWithExactRange() = runBlocking {
        val part = folder.newFile()
        val primary = Response(200, "abc", size = 8)
        val mirror = Response(206, "defgh", "bytes 3-7/8")
        val sources = mutableListOf<String>()
        val states = mutableListOf<Pair<Int, Boolean>>()
        downloadUpdate(release, part, connect = { url ->
            sources.add(url)
            if (url == release.downloadUrl) primary else mirror
        }) { value, fromMirror -> states.add(value to fromMirror) }
        assertEquals(listOf(release.downloadUrl, release.mirrorUrl), sources)
        assertEquals("bytes=3-", mirror.getRequestProperty("Range"))
        assertEquals("identity", mirror.getRequestProperty("Accept-Encoding"))
        assertEquals("abcdefgh", part.readText())
        assertTrue(primary.closed && mirror.closed)
        assertTrue(states.contains(37 to true))
        assertEquals(100 to true, states.last())
    }

    @Test fun fullResponseToRangeReplacesOldPart() = runBlocking {
        val part = folder.newFile().apply { writeText("old") }
        val server = Response(200, "abcdefgh")
        downloadUpdate(release, part, mirrorFirst = true, connect = { url ->
            assertEquals(release.mirrorUrl, url)
            server
        })
        assertEquals("bytes=3-", server.getRequestProperty("Range"))
        assertEquals("abcdefgh", part.readText())
    }

    @Test fun wrongRangeNeverGetsAppendedAndRetryKeepsCorrectOffset() = runBlocking {
        val part = folder.newFile().apply { writeText("abc") }
        try {
            downloadUpdate(release, part, connect = { Response(206, "xxxxx", "bytes 2-6/8") })
            fail("Accepted shifted range")
        } catch (_: UpdateRangeError) { }
        assertEquals("abc", part.readText())
        val next = Response(206, "defgh", "bytes 3-7/8")
        downloadUpdate(release, part, connect = { next })
        assertEquals("bytes=3-", next.getRequestProperty("Range"))
        assertEquals("abcdefgh", part.readText())
    }

    @Test fun stableUpdatesNeverConsultCandidateMirrorAndDiskErrorsDoNotRetry() = runBlocking {
        val stable = release.copy(tag = "v1.0.0")
        var requests = 0
        try {
            downloadUpdate(stable, folder.newFile(), connect = { url ->
                requests++
                assertEquals(stable.downloadUrl, url)
                Response(403, "")
            })
            fail()
        } catch (e: UpdateHttpError) { assertEquals(403, e.code) }
        assertEquals(1, requests)
        val badDir = java.io.File(folder.newFile(), "impossible.part")
        try {
            downloadUpdate(release, badDir, connect = { requests++; Response(200, "abcdefgh") })
            fail()
        } catch (e: UpdateStorageError) {
            assertTrue(updateFailure(e, true).contains("памяти"))
        }
        assertEquals(2, requests)
    }

    @Test fun messagesIdentifyStageAndCauseWithoutExposingRequestDetails() {
        assertTrue(updateFailure(UpdateHttpError(429), false).contains("429"))
        assertTrue(updateFailure(UnknownHostException(), false).contains("DNS"))
        assertTrue(updateFailure(SSLException("private"), false).contains("защищённого"))
        assertTrue(updateFailure(SocketTimeoutException(), true).contains("вовремя"))
        assertTrue(updateFailure(IOException(), false).contains("релизов"))
        val message = updateFailure(IOException("https://example.com/?token=private"), true)
        assertTrue(message.contains("Загрузка APK"))
        assertFalse(message.contains("private"))
    }
}
