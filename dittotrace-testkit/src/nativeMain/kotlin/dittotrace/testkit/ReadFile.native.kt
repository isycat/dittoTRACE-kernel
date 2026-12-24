package dittotrace.testkit

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread

@OptIn(ExperimentalForeignApi::class)
internal actual fun readFile(path: String): ByteArray {
    val file = fopen(path, "rb") ?: error("cannot open $path")
    try {
        var bytes = ByteArray(FIRST_READ)
        var size = 0
        while (true) {
            val read = bytes.usePinned { fread(it.addressOf(size), 1u, (bytes.size - size).convert(), file) }.toInt()
            if (read == 0) return bytes.copyOf(size)
            size += read
            if (size == bytes.size) bytes = bytes.copyOf(2 * size)
        }
    } finally {
        fclose(file)
    }
}

private const val FIRST_READ = 65_536
