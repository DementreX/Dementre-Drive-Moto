package drive.dementre

import android.hardware.usb.*
import java.io.*

internal fun usbVersion(device: UsbDevice, connection: UsbDeviceConnection): Pair<Int, Int> {
    for (index in 0 until device.interfaceCount) {
        val iface = device.getInterface(index)
        if (iface.interfaceClass != 255 || iface.interfaceSubclass != 255 || iface.interfaceProtocol != 0) continue
        val endpoints = (0 until iface.endpointCount).map { iface.getEndpoint(it) }
            .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
        val input = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: continue
        val output = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: continue
        if (!connection.claimInterface(iface, false)) throw IOException("USB-интерфейс занят")
        try {
            val request = ByteArrayOutputStream()
            val source = object : InputStream() {
                private val buffer = ByteArray(input.maxPacketSize.coerceAtLeast(64))
                private var size = 0
                private var offset = 0
                override fun read(): Int {
                    if (offset >= size) {
                        size = connection.bulkTransfer(input, buffer, buffer.size, 2500)
                        if (size <= 0) throw IOException("Телефон не ответил по USB")
                        offset = 0
                    }
                    return buffer[offset++].toInt() and 255
                }
            }
            val sink = object : OutputStream() {
                override fun write(value: Int) = request.write(value)
                override fun flush() {
                    val bytes = request.toByteArray()
                    if (connection.bulkTransfer(output, bytes, bytes.size, 2500) != bytes.size)
                        throw IOException("Не удалось передать запрос по USB")
                }
            }
            return exchangeVersion(source, sink)
        } finally {
            connection.releaseInterface(iface)
        }
    }
    throw IOException("Интерфейс передачи данных AOA не найден")
}
