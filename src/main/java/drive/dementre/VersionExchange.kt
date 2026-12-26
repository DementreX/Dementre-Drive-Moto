package drive.dementre

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

internal fun exchangeVersion(input: InputStream, output: OutputStream): Pair<Int, Int> {
    output.write(byteArrayOf(0, 3, 0, 6, 0, 1, 0, 1, 0, 1))
    output.flush()
    val data = DataInputStream(input)
    if (data.readUnsignedByte() != 0 || data.readUnsignedByte() != 3 ||
        data.readUnsignedShort() != 8 || data.readUnsignedShort() != 2) {
        throw IOException("Неожиданный ответ на запрос версии")
    }
    val major = data.readUnsignedShort()
    val minor = data.readUnsignedShort()
    if (data.readUnsignedShort() != 0 || major == 0) throw IOException("Телефон отклонил версию")
    return major to minor
}
