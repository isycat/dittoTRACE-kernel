package dittotrace.bench

import java.io.File

internal actual val temporaryFolder: String? get() = System.getProperty("java.io.tmpdir")

internal actual fun makeFolder(path: String) {
    File(path).mkdirs()
}

internal actual fun listFolder(path: String): List<String> =
    File(path).listFiles().orEmpty().map { if (it.isDirectory) it.name + "/" else it.name }

internal actual fun readWhole(path: String): ByteArray? = File(path).takeIf { it.isFile }?.readBytes()

internal actual fun writeWhole(path: String, content: ByteArray) = File(path).writeBytes(content)
