package drive.dementre

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

internal fun compareRelease(tag: String, installed: String): Int? {
    fun parts(value: String): List<Int>? {
        val fields = value.removePrefix("v").split('.')
        if (fields.size != 3) return null
        return fields.map { field ->
            if (field.isEmpty() || field.any { it !in '0'..'9' }) return null
            field.toIntOrNull() ?: return null
        }
    }
    val remote = parts(tag) ?: return null
    val local = parts(installed) ?: return null
    return remote.zip(local).map { (a, b) -> a.compareTo(b) }.firstOrNull { it != 0 } ?: 0
}

internal data class ReleaseInfo(val message: String, val tag: String? = null)

internal fun checkRelease(): ReleaseInfo {
    val endpoint = "https://api.github.com/repos/DementreX/Dementre-Drive-Moto/releases/latest"
    val connection = URL(endpoint).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        when (connection.responseCode) {
            404 -> ReleaseInfo("Опубликованный релиз недоступен")
            200 -> {
                val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                val tag = json.getString("tag_name")
                val comparison = compareRelease(tag, BuildConfig.VERSION_NAME)
                when {
                    comparison == null -> ReleaseInfo("Последний релиз: " + tag)
                    comparison > 0 -> {
                        val assets = json.optJSONArray("assets")
                        val hasApk = assets != null && (0 until assets.length()).any {
                            assets.optJSONObject(it)?.optString("name") == "DementreDrive.apk"
                        }
                        ReleaseInfo("Доступно обновление " + tag, tag.takeIf { hasApk })
                    }
                    else -> ReleaseInfo("Установлена актуальная версия")
                }
            }
            else -> ReleaseInfo("Не удалось проверить обновления")
        }
    } catch (_: java.io.IOException) {
        ReleaseInfo("Нет связи с GitHub")
    } catch (_: org.json.JSONException) {
        ReleaseInfo("Не удалось прочитать данные релиза")
    } finally {
        connection.disconnect()
    }
}
