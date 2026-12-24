package dittotrace.testkit

import java.io.File

internal actual fun readFile(path: String): ByteArray = File(path).readBytes()
