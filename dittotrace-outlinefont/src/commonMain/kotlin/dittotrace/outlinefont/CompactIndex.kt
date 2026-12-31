package dittotrace.outlinefont

private const val HEADER = 3
private const val BYTE = 8

private const val FEW_PARTS = 1240
private const val BIAS_OF_FEW = 107
private const val MANY_PARTS = 33900
private const val BIAS_OF_SOME = 1131
private const val BIAS_OF_MANY = 32768

/** The first byte of a number of two bytes, and the least of those that stand for smaller numbers. */
internal const val SHORT_NUMBER = 28
internal const val LEAST_NUMBER = 32

/** The first byte of a number of four bytes with a fraction. */
internal const val LONG_FRACTION = 255

private const val LAST_OF_ONE_BYTE = 246
private const val LAST_ABOVE_ZERO = 250
private const val ZERO = 139
private const val BLOCK = 256
private const val PAST_ONE_BYTE = 108

/** A list of pieces of the [table], the first of which is number 0. */
internal class CompactIndex(private val table: FontTable, private val at: Int) {
    val count = table.u16(at)
    private val size = table.u8(at + 2)
    private val base = at + 2 + size * (count + 1)

    val end: Int get() = if (count == 0) at + 2 else base + offset(count)

    /** What programs add to the number of a part when they call it. */
    val bias: Int get() = if (count < FEW_PARTS) {
        BIAS_OF_FEW
    } else if (count < MANY_PARTS) {
        BIAS_OF_SOME
    } else {
        BIAS_OF_MANY
    }

    private fun offset(i: Int): Int = (0 until size).fold(0) { sum, k -> (sum shl BYTE) or table.u8(at + HEADER + i * size + k) }

    private fun start(i: Int): Int = base + offset(i)

    operator fun get(i: Int): FontTable = if (i in 0 until count) table.part(start(i), start(i + 1) - start(i)) else FontTable.EMPTY
}

/** The whole number that starts with the byte [first] and goes on at [at]. */
internal fun wholeNumber(table: FontTable, first: Int, at: Int): Int = when {
    first == SHORT_NUMBER -> table.i16(at)
    first <= LAST_OF_ONE_BYTE -> first - ZERO
    first <= LAST_ABOVE_ZERO -> (first - LAST_OF_ONE_BYTE - 1) * BLOCK + table.u8(at) + PAST_ONE_BYTE
    else -> -(first - LAST_ABOVE_ZERO - 1) * BLOCK - table.u8(at) - PAST_ONE_BYTE
}

/** How many bytes a [wholeNumber] has after its [first]. */
internal fun lengthAfter(first: Int): Int = when {
    first == SHORT_NUMBER -> 2
    first <= LAST_OF_ONE_BYTE -> 0
    else -> 1
}
