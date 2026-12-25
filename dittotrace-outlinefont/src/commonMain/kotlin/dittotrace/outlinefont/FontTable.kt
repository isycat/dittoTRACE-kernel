package dittotrace.outlinefont

private const val BYTE = 8
private const val MASK = 0xff

/** A part of a font file, whose numbers are big endian. What lies past its end reads as 0, so that a broken file does no harm. */
internal class FontTable(private val bytes: ByteArray, private val from: Int, val size: Int) {
    fun u8(at: Int): Int = if (at in 0 until size) bytes[from + at].toInt() and MASK else 0

    fun i8(at: Int): Int = u8(at).toByte().toInt()

    fun u16(at: Int): Int = (u8(at) shl BYTE) or u8(at + 1)

    fun i16(at: Int): Int = u16(at).toShort().toInt()

    fun u24(at: Int): Int = (u16(at) shl BYTE) or u8(at + 2)

    fun i32(at: Int): Int = (u16(at) shl 2 * BYTE) or u16(at + 2)

    /** An offset or a count, which is never so large in a file that can be read. */
    fun u32(at: Int): Int = i32(at).let { if (it < 0) Int.MAX_VALUE / 2 else it }

    fun tag(at: Int): String = CharArray(TAG_SIZE) { u8(at + it).toChar() }.concatToString()

    fun part(start: Int, length: Int = size - start): FontTable = when {
        start !in 0..size || length <= 0 -> EMPTY
        else -> FontTable(bytes, from + start, minOf(length, size - start))
    }

    fun text(start: Int, length: Int, isWide: Boolean): String = buildString {
        for (at in start until minOf(start + length, size) step if (isWide) 2 else 1) append((if (isWide) u16(at) else u8(at)).toChar())
    }

    companion object {
        const val TAG_SIZE = 4
        val EMPTY = FontTable(ByteArray(0), 0, 0)
    }
}

/** The first of [count] sorted things that is not below what is looked for, where [compare] tells how a thing lies to that. */
internal inline fun search(count: Int, compare: (Int) -> Int): Int {
    var low = 0
    var high = count - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        val order = compare(middle)
        if (order == 0) return middle
        if (order < 0) low = middle + 1 else high = middle - 1
    }
    return -1
}

/** The place of thing [i] of the list at [at], which gives their count and then how far each is from there. */
internal fun FontTable.listed(at: Int, i: Int): Int = at + u16(at + 2 + 2 * i)
