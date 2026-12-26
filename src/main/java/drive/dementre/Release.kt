package drive.dementre

import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal const val GITHUB_REPO = "DementreX/Dementre-Drive-Moto"
internal const val GITHUB_MIRROR = "https://raw.githubusercontent.com/$GITHUB_REPO/updates"
internal const val RELEASES_URL = "https://github.com/$GITHUB_REPO/releases"
internal const val MAX_APK_BYTES = 150L * 1024 * 1024

private val versionPattern = Regex("""v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-rc\.([1-9]\d*))?""")
internal data class AppVersion(val major: Int, val minor: Int, val patch: Int, val rc: Int?) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        val base = compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)
        if (base != 0) return base
        return when {
            rc == null -> if (other.rc == null) 0 else 1
            other.rc == null -> -1
            else -> rc.compareTo(other.rc)
        }
    }

    companion object {
        fun parse(text: String): AppVersion? {
            val match = versionPattern.matchEntire(text) ?: return null
            val parts = match.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: return null }
            return AppVersion(parts[0], parts[1], parts[2], parts.getOrNull(3))
        }
    }
}

internal fun compareRelease(tag: String, installed: String): Int? =
    AppVersion.parse(installed)?.let { local -> AppVersion.parse(tag)?.compareTo(local) }

internal data class ReleaseApk(val tag: String, val size: Long, val sha256: String) {
    val name: String get() = if (tag.contains("-rc.")) "DementreDrive-test.apk" else "DementreDrive.apk"
    val fileName get() = "$tag-$sha256.apk"
    val downloadUrl get() = "$RELEASES_URL/download/$tag/$name"
    val mirrorUrl get() = "$GITHUB_MIRROR/$tag-$name"
}

internal fun eligibleVersion(tag: String, prerelease: Boolean, current: AppVersion): AppVersion? {
    if (!tag.startsWith("v")) return null
    val remote = AppVersion.parse(tag) ?: return null
    if (prerelease != (remote.rc != null) || (current.rc == null && prerelease)) return null
    return remote.takeIf { it > current }
}

internal fun releaseAssets(page: JSONArray, current: AppVersion): List<Pair<AppVersion, ReleaseApk>> = buildList {
    for (index in 0 until page.length()) {
        val release = page.getJSONObject(index)
        if (release.getBoolean("draft")) continue
        val tag = release.getString("tag_name")
        val version = eligibleVersion(tag, release.getBoolean("prerelease"), current) ?: continue
        val assets = release.getJSONArray("assets")
        val name = if (version.rc == null) "DementreDrive.apk" else "DementreDrive-test.apk"
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name") != name || asset.optString("state") != "uploaded") continue
            val size = asset.getLong("size")
            val digest = asset.optString("digest")
            if (size !in 1..MAX_APK_BYTES || !digest.matches(Regex("sha256:[0-9a-f]{64}"))) {
                throw IOException("GitHub не предоставил размер или контрольную сумму APK")
            }
            add(version to ReleaseApk(tag, size, digest.removePrefix("sha256:")))
        }
    }
}

internal fun githubConnection(url: String): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 45000
        useCaches = false
        setRequestProperty("User-Agent", "DementreDrive/" + BuildConfig.VERSION_NAME)
    }

internal data class UpdateCheck(val release: ReleaseApk?, val mirror: Boolean)

internal fun latestUpdate(
    current: AppVersion = requireNotNull(AppVersion.parse(BuildConfig.VERSION_NAME)),
    connect: (String) -> HttpURLConnection = ::githubConnection
): UpdateCheck {
    val failure = try {
        return UpdateCheck(readReleases(current, false, connect), false)
    } catch (e: IOException) { e }
      catch (e: JSONException) { e }
    if (current.rc == null) throw failure
    // The mirror carries only the latest signed candidate. Never use its contents to
    // overwrite a successful primary result or to move a stable installation onto RC.
    return try {
        UpdateCheck(readReleases(current, true, connect), true)
    } catch (_: IOException) { throw failure }
      catch (_: JSONException) { throw failure }
}

private fun readReleases(current: AppVersion, mirror: Boolean, connect: (String) -> HttpURLConnection): ReleaseApk? {
    var best: Pair<AppVersion, ReleaseApk>? = null
    var number = 1
    do {
        val url = if (mirror) "$GITHUB_MIRROR/releases.json"
            else "https://api.github.com/repos/$GITHUB_REPO/releases?per_page=100&page=$number"
        val connection = connect(url)
        val more = try {
            if (!mirror) connection.setRequestProperty("Accept", "application/vnd.github+json")
            if (connection.responseCode != 200) throw UpdateHttpError(connection.responseCode)
            val page = connection.inputStream.bufferedReader().use { JSONArray(it.readText()) }
            val candidate = releaseAssets(page, current).filter { !mirror || it.first.rc != null }.maxByOrNull { it.first }
            if (candidate != null && (best == null || candidate.first > best.first)) best = candidate
            !mirror && connection.getHeaderField("Link")?.contains("rel=\"next\"") == true
        } finally { connection.disconnect() }
        number++
    } while (more)
    return best?.second
}
