package dittotrace.barcode

/** A code as a grid of modules, or as the reason why a text has none. */
sealed interface Code {
    data class Refused(val reason: Reason) : Code

    enum class Reason { EMPTY, TOO_LONG, WRONG_CHARACTER }
}

/** The modules of a code. One of bars has one row. */
class Modules(val width: Int, val height: Int) : Code {
    private val dark = BooleanArray(width * height)

    fun isDark(x: Int, y: Int): Boolean = dark[y * width + x]

    internal operator fun set(x: Int, y: Int, value: Boolean) {
        dark[y * width + x] = value
    }

    /** Calls [action] with every longest run of dark modules in a row. */
    inline fun forEachRun(action: (x: Int, y: Int, length: Int) -> Unit) {
        for (y in 0 until height) {
            var x = 0
            while (x < width) {
                val start = x
                while (x < width && isDark(x, y)) x++
                if (x > start) action(start, y, x - start) else x++
            }
        }
    }
}

/** How much of a code of squares can be lost before it cannot be read. */
enum class Redundancy { LOW, MEDIUM, QUARTER, HIGH }

/** Bits one after the other. */
internal class Bits {
    private var room = BooleanArray(FIRST_ROOM)
    var size = 0
        private set

    operator fun get(index: Int): Boolean = room[index]

    /** Adds the lowest [count] bits of [value], the highest of them first. */
    fun add(value: Int, count: Int) {
        if (size + count > room.size) room = room.copyOf(maxOf(room.size * 2, size + count))
        for (bit in count - 1 downTo 0) room[size++] = value shr bit and 1 != 0
    }

    /** The bits from the start in [count] bytes. Those after the end are 0. */
    fun bytes(count: Int): IntArray = IntArray(count) { byte ->
        (0 until BYTE).fold(0) { value, bit ->
            val index = byte * BYTE + bit
            value shl 1 or if (index < size && room[index]) 1 else 0
        }
    }

    private companion object {
        const val FIRST_ROOM = 256
    }
}

internal const val BYTE = 8

/** The characters of the text as the bytes of ISO 8859-1, or null where one is not in that. */
internal fun String.latinBytes(): IntArray? = if (all { it.code <= HIGHEST_BYTE }) IntArray(length) { this[it].code } else null

internal val String.isAscii: Boolean get() = all { it.code < ASCII_END }

internal fun String.utf8Bytes(): IntArray = encodeToByteArray().let { bytes -> IntArray(bytes.size) { bytes[it].toInt() and HIGHEST_BYTE } }

internal const val HIGHEST_BYTE = 0xff
internal const val ASCII_END = 128

/** The number by which codes say that their bytes are UTF-8. */
internal const val UTF8_CHARSET = 26
