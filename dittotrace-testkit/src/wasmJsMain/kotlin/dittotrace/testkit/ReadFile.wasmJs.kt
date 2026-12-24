package dittotrace.testkit

internal actual fun readFile(path: String): ByteArray {
    val bytes = open(path)
    return ByteArray(sizeOf(bytes)) { byteAt(bytes, it) }
}

@JsFun("(path) => new Int8Array(readbuffer(path))")
private external fun open(path: String): JsAny

@JsFun("(bytes) => bytes.length")
private external fun sizeOf(bytes: JsAny): Int

@JsFun("(bytes, index) => bytes[index]")
private external fun byteAt(bytes: JsAny, index: Int): Byte
