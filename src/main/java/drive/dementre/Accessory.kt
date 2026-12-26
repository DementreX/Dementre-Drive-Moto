package drive.dementre

internal fun isAccessory(vendorId: Int, productId: Int): Boolean =
    vendorId == 0x18d1 && productId in setOf(0x2d00, 0x2d01, 0x2d04, 0x2d05)

internal fun startAccessory(send: (request: Int, index: Int, data: ByteArray) -> Int): Boolean {
    val descriptors = listOf("Android", "Android Auto", "Dementre Drive", "1.0")
    for ((index, descriptor) in descriptors.withIndex()) {
        val data = descriptor.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        if (send(52, index, data) != data.size) return false
    }
    return send(53, 0, byteArrayOf()) == 0
}
