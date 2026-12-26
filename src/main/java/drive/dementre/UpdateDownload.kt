package drive.dementre

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal class UpdateHttpError(val code: Int) : IOException("HTTP $code")
internal class UpdateStorageError(val detail: String, cause: Throwable? = null) : IOException(detail, cause)
internal class UpdateRangeError : IOException("Unexpected APK range")

internal fun updateFailure(e: IOException, downloading: Boolean): String {
    val step = if (downloading) "Загрузка APK" else "Проверка релизов"
    val reason = when (e) {
        is UpdateStorageError -> return e.detail
        is UpdateHttpError -> when (e.code) {
            403, 429 -> "GitHub ограничил доступ (HTTP ${e.code}). Повторите позже."
            404 -> "Файл на GitHub недоступен (HTTP 404). Откройте релизы."
            else -> "GitHub вернул HTTP ${e.code}. Повторите позже."
        }
        is UnknownHostException -> "Адрес GitHub не найден. Проверьте интернет и DNS."
        is SSLException -> "Ошибка защищённого соединения. Проверьте дату и время Android."
        is SocketTimeoutException -> "Сервер не ответил вовремя. Проверьте интернет и повторите."
        is EOFException -> "Соединение прервано. Нажмите «Проверить сейчас» для продолжения."
        is UpdateRangeError -> "Сервер вернул неверную часть файла. Повторите загрузку."
        else -> "Нет соединения с GitHub. Проверьте доступ в интернет вне Wi-Fi CarPlay."
    }
    return "$step. $reason"
}

internal inline fun <T> updateStorage(block: () -> T): T = try {
    block()
} catch (e: UpdateStorageError) {
    throw e
} catch (e: IOException) {
    throw UpdateStorageError("Не удалось записать APK. Проверьте свободное место в памяти Android.", e)
} catch (e: SecurityException) {
    throw UpdateStorageError("Android запретил запись APK в кеш приложения.", e)
}

private fun checkSpace(file: File, remaining: Long) {
    val available = file.parentFile?.usableSpace ?: return
    if (available in 1 until remaining) {
        val missing = (remaining - available + 1048575) / 1048576
        throw UpdateStorageError("Недостаточно места для APK. Освободите ещё хотя бы $missing МБ и повторите.")
    }
}

/** Resume only the identical tag and digest. Never append a full 200 response or a different byte range. */
internal suspend fun downloadUpdate(
    release: ReleaseApk,
    part: File,
    mirrorFirst: Boolean = false,
    connect: (String) -> HttpURLConnection = ::githubConnection,
    progress: (Int, Boolean) -> Unit = { _, _ -> }
) {
    val sources = if (release.tag.contains("-rc.")) listOf(mirrorFirst, !mirrorFirst) else listOf(false)
    var firstError: IOException? = null
    for (mirror in sources) {
        currentCoroutineContext().ensureActive()
        if (part.length() == release.size) return
        try {
            val url = if (mirror) release.mirrorUrl else release.downloadUrl
            fetchApk(connect(url), release.size, part) { percent -> progress(percent, mirror) }
            return
        } catch (e: UpdateStorageError) {
            throw e
        } catch (e: IOException) {
            // A stale mirror may return 404. Keep the primary cause for diagnostics.
            if (firstError == null || (firstError is UpdateHttpError && e !is UpdateHttpError)) firstError = e
        }
    }
    throw requireNotNull(firstError)
}

private suspend fun fetchApk(conn: HttpURLConnection, expected: Long, part: File, progress: (Int) -> Unit) {
    try {
        val offset = part.length().takeIf { it in 1 until expected } ?: 0L
        checkSpace(part, expected - offset)
        conn.setRequestProperty("Accept-Encoding", "identity")
        if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
        val code = conn.responseCode
        val append = when (code) {
            200 -> false
            206 -> {
                if (conn.getHeaderField("Content-Range") != "bytes $offset-${expected - 1}/$expected")
                    throw UpdateRangeError()
                true
            }
            416 -> {
                if (offset > 0) updateStorage { FileOutputStream(part).close() }
                throw UpdateRangeError()
            }
            else -> throw UpdateHttpError(code)
        }
        var total = if (append) offset else 0L
        val length = conn.contentLengthLong
        if (length >= 0 && length != expected - total) throw UpdateRangeError()
        if (conn.contentType?.startsWith("text/", ignoreCase = true) == true) throw UpdateRangeError()
        var lastPercent = -1
        val buffer = ByteArray(64 * 1024)
        conn.inputStream.use { input ->
            val output = updateStorage { FileOutputStream(part, append) }
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val percent = (total * 100 / expected).toInt()
                    if (percent != lastPercent) {
                        progress(percent)
                        lastPercent = percent
                    }
                    val n = input.read(buffer)
                    if (n == -1) break
                    total += n
                    if (total > expected) throw InvalidUpdate("APK превышает ожидаемый размер")
                    updateStorage { output.write(buffer, 0, n) }
                }
            } finally { updateStorage { output.close() } }
        }
        if (total < expected) throw EOFException()
    } finally { conn.disconnect() }
}
