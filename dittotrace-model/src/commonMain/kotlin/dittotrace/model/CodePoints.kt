package dittotrace.model

/** The Unicode characters of [text], those of two units joined. */
fun codePoints(text: String): Sequence<Int> = sequence {
    var i = 0
    while (i < text.length) {
        val point = text.codePointAt(i)
        yield(point)
        i += if (point > Char.MAX_VALUE.code) 2 else 1
    }
}

/** The Unicode character at [index], which may take two units. */
fun String.codePointAt(index: Int): Int {
    val high = this[index]
    if (!high.isHighSurrogate() || index + 1 >= length || !this[index + 1].isLowSurrogate()) return high.code
    return FIRST_OF_TWO + (high - Char.MIN_HIGH_SURROGATE shl HALF_BITS) + (this[index + 1] - Char.MIN_LOW_SURROGATE)
}

private const val FIRST_OF_TWO = 0x10000
private const val HALF_BITS = 10
