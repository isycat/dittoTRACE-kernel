package dittotrace.bench

internal actual val temporaryFolder: String? get() = null

internal actual fun makeFolder(path: String): Unit = error("There is no disk")

internal actual fun listFolder(path: String): List<String> = error("There is no disk")

internal actual fun readWhole(path: String): ByteArray? = error("There is no disk")

internal actual fun writeWhole(path: String, content: ByteArray): Unit = error("There is no disk")
