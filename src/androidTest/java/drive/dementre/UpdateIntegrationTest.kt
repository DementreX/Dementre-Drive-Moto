package drive.dementre

import android.net.Uri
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
        } finally { file.delete() }
    }
}
