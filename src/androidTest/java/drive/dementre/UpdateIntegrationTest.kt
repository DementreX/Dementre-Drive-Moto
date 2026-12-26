package drive.dementre

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.io.File
import java.io.RandomAccessFile
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class UpdateIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val hash = "ab".repeat(32)

    @Test fun limitedGitHubApiUsesOnlyVerifiedCandidateMetadata() {
        val called = mutableListOf<String>()
        val feed = """[{"tag_name":"v1.0.0-rc.9","draft":false,"prerelease":true,"assets":[
            {"name":"DementreDrive-test.apk","state":"uploaded","size":24,"digest":"sha256:$hash"}]}]"""
        fun connection(address: String): HttpURLConnection {
            called.add(address)
            return object : HttpURLConnection(URL(address)) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun getResponseCode() = if (address.startsWith(GITHUB_MIRROR)) 200 else 429
                override fun getInputStream() = feed.byteInputStream()
            }
        }
        val result = latestUpdate(AppVersion.parse("1.0.0-rc.7")!!, ::connection)
        assertTrue(result.mirror)
        assertEquals(ReleaseApk("v1.0.0-rc.9", 24, hash), result.release)
        assertEquals("$GITHUB_MIRROR/releases.json", called.last())
        assertEquals(2, called.size)
        assertNull(latestUpdate(AppVersion.parse("1.0.0-rc.9")!!, ::connection).release)
        called.clear()
        try {
            latestUpdate(AppVersion.parse("1.0.0")!!, ::connection)
            fail("Stable channel must not consult the RC mirror")
        } catch (e: UpdateHttpError) { assertEquals(429, e.code) }
        assertEquals(1, called.size)
    }

    @Test fun interruptedDownloadIsPrivateAndCorruptionDiscardsPartial() = runBlocking {
        val release = ReleaseApk("v99.1.0", 8L, hash)
        val part = File(updateDir(context), release.fileName + ".part")
        val ready = File(updateDir(context), release.fileName)
        try {
            try {
                stageUpdate(context, release) { it.writeText("abc"); throw IOException("offline") }
                fail()
            } catch (_: IOException) { }
            assertEquals("abc", part.readText())
            assertFalse(ready.exists())
            try {
                stageUpdate(context, release) {
                    assertEquals("abc", it.readText())
                    it.appendText("defgh")
                }
                fail("Invalid hash accepted")
            } catch (_: InvalidUpdate) { }
            assertFalse(part.exists())
            assertFalse(ready.exists())
        } finally { part.delete() }
    }

    @Test fun feedUsesCorrectAssetAndChannel() {
        val page = JSONArray("""[
            {"tag_name":"v3.0.0","draft":true,"prerelease":false},
            {"tag_name":"v2.0.0-rc.2","draft":false,"prerelease":true,"assets":[
                {"name":"DementreDrive-test.apk","state":"uploaded","size":24,"digest":"sha256:$hash"}]},
            {"tag_name":"v1.1.0","draft":false,"prerelease":false,"assets":[
                {"name":"sources.zip","state":"uploaded"},
                {"name":"DementreDrive.apk","state":"uploaded","size":32,"digest":"sha256:$hash"}]}
        ]""")
        fun tags(version: String) = releaseAssets(page, AppVersion.parse(version)!!).map { it.second.tag }
        assertEquals(listOf("v1.1.0"), tags("1.0.0"))
        assertEquals(listOf("v2.0.0-rc.2", "v1.1.0"), tags("1.0.0-rc.1"))
        assertTrue(tags("3.0.0").isEmpty())
    }

    @Test fun verifiesCachesAndSharesARealSignedUpgrade() = runBlocking {
        val assets = instrumentation.context.assets
        assumeTrue("Build with ci/build-upgrade-fixture.sh", assets.list("").orEmpty().contains("upgrade.apk"))
        fun metadata(input: InputStream): ReleaseApk = input.use {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(32 * 1024)
            var size = 0L
            while (true) {
                val n = it.read(buffer)
                if (n == -1) break
                digest.update(buffer, 0, n)
                size += n
            }
            ReleaseApk("v99.0.0", size, digest.digest().joinToString("") { byte -> "%02x".format(byte) })
        }
        fun copyFixture(target: File) {
            assets.open("upgrade.apk").use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        val release = metadata(assets.open("upgrade.apk"))
        val file = stageUpdate(context, release) { copyFixture(it) }
        val installOnDisposableDevice = InstrumentationRegistry.getArguments().getString("exerciseInstall") == "true"
        try {
            assertEquals(file, stageUpdate(context, release) { fail("Already cached") })
            val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
            assertEquals(release, metadata(requireNotNull(context.contentResolver.openInputStream(uri))))
            RandomAccessFile(file, "rw").use { apk ->
                apk.seek(100)
                val old = apk.readUnsignedByte()
                apk.seek(100)
                apk.writeByte(old xor 1)
            }
            try {
                verifyUpdate(context, file, release)
                fail("Modified APK accepted")
            } catch (_: InvalidUpdate) { }
            assertEquals(file, stageUpdate(context, release) { copyFixture(it) })
            try {
                verifyUpdate(context, file, release.copy(tag = "v99.0.1"))
                fail("Mismatching APK version accepted")
            } catch (_: InvalidUpdate) { }
            if (installOnDisposableDevice) {
                val prefs = Updates.prefs(context)
                prefs.edit().putString("tag", release.tag).putString("digest", release.sha256)
                    .putLong("size", release.size).putBoolean("enabled", true).commit()
                if (Build.VERSION.SDK_INT >= 31) {
                    assertTrue(context.packageManager.canRequestPackageInstalls())
                    attemptAutoInstall(context, release, file)
                    // Successful replacement terminates this process. Otherwise exercise the confirmation flow.
                    withTimeout(45000) {
                        while (prefs.getString("manualDigest", null) != release.sha256) delay(100)
                    }
                }
                context.startActivity(Intent(context, UpdatesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val ui = UiDevice.getInstance(instrumentation)
                requireNotNull(ui.wait(Until.findObject(By.text("Установить v99.0.0")), 15000)).click()
                val confirm = ui.wait(Until.findObject(By.res("android", "button1")), 15000)
                requireNotNull(confirm) { "System installer confirmation was not shown" }.click()
            }
        } finally { if (!installOnDisposableDevice) file.delete() }
    }
}
