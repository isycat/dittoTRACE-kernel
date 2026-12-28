package dittotrace.bench

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.closedir
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.system

internal actual val temporaryFolder: String? get() = "/tmp"

internal actual fun makeFolder(path: String) {
    check(system("mkdir -p '$path'") == 0) { "cannot make the folder $path" }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun listFolder(path: String): List<String> {
    val folder = opendir(path) ?: return emptyList()
    val names = generateSequence { readdir(folder)?.pointed?.d_name?.toKString() }.filter { it != "." && it != ".." }.toList()
    closedir(folder)
    return names.map { if (isFolder("$path/$it")) "$it/" else it }
}

@OptIn(ExperimentalForeignApi::class)
private fun isFolder(path: String): Boolean = opendir(path)?.also { closedir(it) } != null

@OptIn(ExperimentalForeignApi::class)
internal actual fun readWhole(path: String): ByteArray? {
    val file = if (isFolder(path)) null else fopen(path, "rb")
    if (file == null) return null
    fseek(file, 0, SEEK_END)
    val bytes = ByteArray(ftell(file).toInt())
    fseek(file, 0, SEEK_SET)
    if (bytes.isNotEmpty()) bytes.usePinned { fread(it.addressOf(0), 1u, bytes.size.convert(), file) }
    fclose(file)
    return bytes
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun writeWhole(path: String, content: ByteArray) {
    val file = fopen(path, "wb") ?: error("cannot write $path")
    if (content.isNotEmpty()) content.usePinned { fwrite(it.addressOf(0), 1u, content.size.convert(), file) }
    fclose(file)
}
