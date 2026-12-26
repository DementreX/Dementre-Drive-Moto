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

@RunWith(AndroidJUnit4::class)
class UpdateIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val hash = "ab".repeat(32)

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
        val source = assets.open("upgrade.apk").use { it.readBytes() }
        val sum = MessageDigest.getInstance("SHA-256").digest(source).joinToString("") { "%02x".format(it) }
        val release = ReleaseApk("v99.0.0", source.size.toLong(), sum)
        val file = stageUpdate(context, release) { it.writeBytes(source) }
        val installOnDisposableDevice = InstrumentationRegistry.getArguments().getString("exerciseInstall") == "true"
        try {
            assertEquals(file, stageUpdate(context, release) { fail("Already cached") })
            val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
            assertEquals(source.size, context.contentResolver.openInputStream(uri)!!.use { it.readBytes().size })
            file.writeBytes(source.copyOf().apply { this[100] = (this[100].toInt() xor 1).toByte() })
            try {
                verifyUpdate(context, file, release)
                fail("Modified APK accepted")
            } catch (_: InvalidUpdate) { }
            assertEquals(file, stageUpdate(context, release) { it.writeBytes(source) })
            try {
                verifyUpdate(context, file, release.copy(tag = "v99.0.1"))
                fail("Mismatching APK version accepted")
            } catch (_: InvalidUpdate) { }
            if (installOnDisposableDevice) {
                val prefs = Updates.prefs(context)
                prefs.edit().putString("tag", release.tag).putString("digest", sum)
                    .putLong("size", release.size).putBoolean("enabled", true).commit()
                if (Build.VERSION.SDK_INT >= 31) {
                    assertTrue(context.packageManager.canRequestPackageInstalls())
                    attemptAutoInstall(context, release, file)
                    // Successful replacement terminates this process. Otherwise exercise the confirmation flow.
                    withTimeout(45000) {
                        while (prefs.getString("manualDigest", null) != sum) delay(100)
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
