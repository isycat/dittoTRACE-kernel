package dittotrace.barcode

/** How QR codes write characters: digits by threes, signs of a short list by pairs, or whole bytes. */
internal enum class QrMode { DIGITS, SIGNS, BYTES }

/** The bits that a mode takes in one kind of code, by [QrMode]: those that name it are [indicator] in [indicatorBits]. */
internal class QrHeads(val indicator: IntArray, val indicatorBits: Int, val countBits: IntArray, val unusable: Set<QrMode> = emptySet())

/** Finds how [bytes] take the fewest bits, and writes them. */
internal class QrText(private val bytes: IntArray, private val heads: QrHeads, private val charset: Int? = null) {
    private val modes: Array<QrMode> = cheapestModes()

    val size: Int =
        charsetBits + stretches().sumOf { (mode, range) -> heads.indicatorBits + heads.countBits[mode.ordinal] + bodyBits(mode, range) }

    private val charsetBits: Int get() = if (charset == null) 0 else CHARSET_INDICATOR_BITS + BYTE

    private fun bodyBits(mode: QrMode, range: IntRange): Int {
        val length = range.last - range.first + 1
        return when (mode) {
            QrMode.DIGITS -> length / DIGITS_IN_GROUP * digitBits(DIGITS_IN_GROUP) + digitBits(length % DIGITS_IN_GROUP)
            QrMode.SIGNS -> length / 2 * signBits(2) + length % 2 * signBits(1)
            QrMode.BYTES -> length * BYTE
        }
    }

    private fun digitBits(count: Int) = if (count == 0) 0 else BITS_PER_DIGIT * count + 1

    private fun signBits(count: Int) = BITS_PER_SIGN * count + 1

    private fun stretches(): List<Pair<QrMode, IntRange>> = buildList {
        var start = 0
        for (i in 1..bytes.size) {
            if (i == bytes.size || modes[i] != modes[start]) {
                add(modes[start] to (start until i))
                start = i
            }
        }
    }

    /** Goes over the text once and keeps what the cheapest way to each mode costs, in sixths of a bit. */
    private fun cheapestModes(): Array<QrMode> {
        val count = QrMode.entries.size
        val headCosts = IntArray(count) { mode ->
            if (QrMode.entries[mode] in heads.unusable) UNUSABLE else (heads.countBits[mode] + heads.indicatorBits) * PART
        }
        var costs = headCosts.copyOf()
        val before = ByteArray(bytes.size * count) { -1 }
        val own = OwnCosts()
        for (i in bytes.indices) {
            val next = IntArray(count) { mode ->
                val cost = own.at(i, QrMode.entries[mode])
                if (cost < 0) return@IntArray 0
                before[i * count + mode] = mode.toByte()
                costs[mode] + cost
            }
            for (change in 0 until count * count) {
                val to = change / count
                val from = change % count
                if (from == to || before[i * count + from] < 0) continue
                val cost = next[from] + headCosts[to]
                if (before[i * count + to] >= 0 && cost >= next[to]) continue
                next[to] = cost
                before[i * count + to] = from.toByte()
            }
            costs = next
        }
        var mode = costs.indices.minBy { costs[it] }
        val found = Array(bytes.size) { QrMode.BYTES }
        for (i in bytes.indices.reversed()) {
            mode = before[i * count + mode].toInt()
            found[i] = QrMode.entries[mode]
        }
        return found
    }

    /** What the characters cost within a mode. The first of a group of characters pays for how long that is. */
    private inner class OwnCosts {
        private var digitsEnd = 0
        private var digitCost = 0
        private var signsEnd = 0

        /** The cost of character [i] in [mode], or -1 where that has not got it. */
        fun at(i: Int, mode: QrMode): Int = when {
            mode in heads.unusable && mode == QrMode.BYTES -> UNUSABLE
            mode == QrMode.BYTES -> BYTE * PART
            mode == QrMode.DIGITS -> digit(i)
            else -> sign(i).let { if (it >= 0 && mode in heads.unusable) UNUSABLE else it }
        }

        private fun digit(i: Int): Int {
            if (i >= digitsEnd) {
                var end = i
                while (end < bytes.size && end < i + DIGITS_IN_GROUP && bytes[end].isDigit) end++
                digitsEnd = end
                digitCost = when (end - i) {
                    0 -> -1
                    else -> digitBits(end - i) * PART / (end - i)
                }
            }
            return digitCost
        }

        private fun sign(i: Int): Int {
            if (i < signsEnd) return if (i < bytes.lastIndex) PAIRED_SIGN else SINGLE_SIGN
            if (signValue(bytes[i]) < 0) return -1
            val isPair = i < bytes.lastIndex && signValue(bytes[i + 1]) >= 0
            signsEnd = if (isPair) i + 2 else i + 1
            return if (isPair) PAIRED_SIGN else SINGLE_SIGN
        }
    }

    fun writeTo(bits: Bits) {
        if (charset != null) {
            bits.add(CHARSET_INDICATOR, CHARSET_INDICATOR_BITS)
            bits.add(charset, BYTE)
        }
        for ((mode, range) in stretches()) {
            bits.add(heads.indicator[mode.ordinal], heads.indicatorBits)
            bits.add(range.last - range.first + 1, heads.countBits[mode.ordinal])
            when (mode) {
                QrMode.DIGITS -> range.chunked(DIGITS_IN_GROUP).forEach { group ->
                    bits.add(group.fold(0) { value, i -> value * TEN + bytes[i] - '0'.code }, digitBits(group.size))
                }
                QrMode.SIGNS -> range.chunked(2).forEach { group ->
                    bits.add(group.fold(0) { value, i -> value * SIGNS.length + signValue(bytes[i]) }, signBits(group.size))
                }
                QrMode.BYTES -> range.forEach { bits.add(bytes[it], BYTE) }
            }
        }
    }

    private companion object {
        const val PART = 6
        const val UNUSABLE = 774
        const val DIGITS_IN_GROUP = 3

        /** A group of digits, or a pair of signs, takes one bit more than these. */
        const val BITS_PER_DIGIT = 3
        const val BITS_PER_SIGN = 5
        const val PAIRED_SIGN = 33
        const val SINGLE_SIGN = 36
        const val CHARSET_INDICATOR = 7
        const val CHARSET_INDICATOR_BITS = 4
    }
}

private const val SIGNS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

private val SIGN_VALUES = IntArray(ASCII_END) { SIGNS.indexOf(it.toChar()) }

/** The number of a character among the signs that take less room than a byte, or -1. */
internal fun signValue(byte: Int): Int = if (byte < ASCII_END) SIGN_VALUES[byte] else -1

internal const val TEN = 10

internal val Int.isDigit: Boolean get() = this in '0'.code..'9'.code
