package dittotrace.packing

/** The DEFLATE packing of RFC 1951, which ZIP files are packed with. The same bytes always pack to the same bytes. */
object Deflate {
    fun pack(data: ByteArray): ByteArray = Deflater(data).pack()

    /** The bytes that [data] unpacks to. There are [size] of them: to make fewer or more is a [PackingError]. */
    fun unpack(data: ByteArray, size: Int): ByteArray = Inflater(data, size).unpack()

    /** The same between the head and the check sum of RFC 1950, as PDF and PNG files have it. */
    fun packWithSum(data: ByteArray): ByteArray {
        val packed = pack(data)
        val sum = adler32(data)
        return ByteArray(2 + packed.size + Int.SIZE_BYTES).also { all ->
            HEAD_WITH_SUM.copyInto(all)
            packed.copyInto(all, 2)
            repeat(Int.SIZE_BYTES) { all[all.size - 1 - it] = (sum ushr (it * Byte.SIZE_BITS)).toByte() }
        }
    }

    private val HEAD_WITH_SUM = byteArrayOf(0x78, 0x9C.toByte())
    internal const val STORED = 0
    internal const val FIXED = 1
    internal const val DYNAMIC = 2
    internal const val END_OF_BLOCK = 256
    internal const val LITERAL_CODES = 286
    internal const val DISTANCE_CODES = 30
    internal const val LONGEST_CODE = 15

    /** The bits for how many lengths there are of literals, of distances and of the codes for lengths, and the least that there can be. */
    internal const val COUNT_BITS = 5
    internal const val ORDER_COUNT_BITS = 4
    internal const val ORDER_BITS = 3
    internal const val LEAST_LITERALS = 257
    internal const val LEAST_ORDER = 4
    internal const val COPY_LAST = 16
    internal const val FEW_ZEROS = 17
    internal const val MANY_ZEROS = 18

    /** The fewest lengths that each of the last three stands for, from [COPY_LAST] on, and the bits for how many more there are. */
    internal val RUN_BASE = intArrayOf(3, 3, 11)
    internal val RUN_EXTRA = intArrayOf(2, 3, 7)

    /** The order in which the lengths of the codes for lengths are written. */
    internal val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    internal val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    internal val LENGTH_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
    )
    internal val DISTANCE_EXTRA = IntArray(DISTANCE_CODES) { maxOf(0, it / 2 - 1) }
    internal val DISTANCE_BASE = IntArray(DISTANCE_CODES).also { bases ->
        var base = 1
        for (code in bases.indices) {
            bases[code] = base
            base += 1 shl DISTANCE_EXTRA[code]
        }
    }
    internal val FIXED_LITERALS = IntArray(288) {
        when {
            it < 144 -> 8
            it < 256 -> 9
            it < 280 -> 7
            else -> 8
        }
    }
    internal val FIXED_DISTANCES = IntArray(32) { 5 }
}

private class Inflater(data: ByteArray, private val size: Int) {
    private val input = PackedBits(data)
    private val out = Output(size)

    fun unpack(): ByteArray {
        do {
            val isLast = input.read(1) == 1
            when (input.read(2)) {
                Deflate.STORED -> stored()
                Deflate.FIXED -> coded(FIXED_LITERALS, FIXED_DISTANCES)
                Deflate.DYNAMIC -> dynamic()
                else -> fail("a block of a kind that does not exist")
            }
        } while (!isLast)
        ensure(out.size == size) { "fewer bytes than there should be" }
        return out.bytes()
    }

    private fun stored() {
        input.align()
        val length = input.read(Short.SIZE_BITS)
        ensure(length xor LARGEST_STORED == input.read(Short.SIZE_BITS)) { "a stored block with two lengths" }
        ensure(length <= size - out.size) { "more bytes than there should be" }
        repeat(length) { out.put(input.read(Byte.SIZE_BITS).toByte()) }
    }

    private fun dynamic() {
        val literalCount = input.read(Deflate.COUNT_BITS) + Deflate.LEAST_LITERALS
        val distanceCount = input.read(Deflate.COUNT_BITS) + 1
        val order = IntArray(Deflate.ORDER.size)
        repeat(input.read(Deflate.ORDER_COUNT_BITS) + Deflate.LEAST_ORDER) { order[Deflate.ORDER[it]] = input.read(Deflate.ORDER_BITS) }
        val codes = CodeTable(order)
        val lengths = IntArray(literalCount + distanceCount)
        var at = 0
        while (at < lengths.size) {
            val symbol = codes.read(input)
            val run = symbol - Deflate.COPY_LAST
            val times = if (run < 0) 1 else Deflate.RUN_BASE[run] + input.read(Deflate.RUN_EXTRA[run])
            ensure(at > 0 || run != 0) { "a length repeated before there is one" }
            val value = if (run < 0) {
                symbol
            } else if (run == 0) {
                lengths[at - 1]
            } else {
                0
            }
            ensure(at + times <= lengths.size) { "more lengths of codes than there should be" }
            lengths.fill(value, at, at + times)
            at += times
        }
        coded(CodeTable(lengths.copyOf(literalCount)), CodeTable(lengths.copyOfRange(literalCount, lengths.size)))
    }

    private fun coded(literals: CodeTable, distances: CodeTable) {
        while (true) {
            val symbol = literals.read(input)
            if (symbol == Deflate.END_OF_BLOCK) return
            if (symbol < Deflate.END_OF_BLOCK) {
                ensure(out.size < size) { "more bytes than there should be" }
                out.put(symbol.toByte())
                continue
            }
            val code = symbol - Deflate.END_OF_BLOCK - 1
            ensure(code < Deflate.LENGTH_BASE.size) { "a length that does not exist" }
            val length = Deflate.LENGTH_BASE[code] + input.read(Deflate.LENGTH_EXTRA[code])
            val far = distances.read(input)
            ensure(far < Deflate.DISTANCE_CODES) { "a distance that does not exist" }
            val distance = Deflate.DISTANCE_BASE[far] + input.read(Deflate.DISTANCE_EXTRA[far])
            ensure(length <= size - out.size) { "more bytes than there should be" }
            out.copy(distance, length)
        }
    }

    private companion object {
        const val LARGEST_STORED = 0xFFFF
        val FIXED_LITERALS = CodeTable(Deflate.FIXED_LITERALS)
        val FIXED_DISTANCES = CodeTable(Deflate.FIXED_DISTANCES)
    }
}

/** Bits read from the lowest of each byte. */
private class PackedBits(private val data: ByteArray) {
    private var at = 0
    private var held = 0L
    private var count = 0

    /** The next bits without going past them, with zeros after the end of the data. */
    fun peek(bits: Int): Int {
        while (count < bits && at < data.size) {
            held = held or (data[at++].toUByte().toLong() shl count)
            count += Byte.SIZE_BITS
        }
        return (held and ((1L shl bits) - 1)).toInt()
    }

    fun skip(bits: Int) {
        ensure(bits <= count) { "the packed data ends too early" }
        held = held ushr bits
        count -= bits
    }

    fun read(bits: Int): Int = peek(bits).also { skip(bits) }

    fun align() = skip(count % Byte.SIZE_BITS)
}

/** Finds symbols by codes of the given [lengths]: short codes at once, and long ones bit by bit. */
private class CodeTable(lengths: IntArray) {
    private val counts = IntArray(Deflate.LONGEST_CODE + 1)
    private val sorted: IntArray

    /** For each value of the next bits the symbol and, in the lowest four bits, the length of its code; 0 where that is longer. */
    private val quick = IntArray(1 shl QUICK_BITS)

    init {
        for (length in lengths) if (length > 0) counts[length]++
        var free = 1
        for (length in 1..Deflate.LONGEST_CODE) {
            free = free * 2 - counts[length]
            ensure(free >= 0) { "more codes than there is room for" }
        }
        val starts = IntArray(Deflate.LONGEST_CODE + 2)
        for (length in 1..Deflate.LONGEST_CODE) starts[length + 1] = starts[length] + counts[length]
        sorted = IntArray(starts.last())
        for ((symbol, length) in lengths.withIndex()) if (length > 0) sorted[starts[length]++] = symbol
        val codes = codesOf(lengths)
        for ((symbol, length) in lengths.withIndex()) {
            if (length !in 1..QUICK_BITS) continue
            for (bits in codes[symbol] until quick.size step (1 shl length)) quick[bits] = (symbol shl LENGTH_BITS) or length
        }
    }

    fun read(input: PackedBits): Int {
        val bits = input.peek(Deflate.LONGEST_CODE)
        val entry = quick[bits and (quick.size - 1)]
        if (entry != 0) {
            input.skip(entry and ((1 shl LENGTH_BITS) - 1))
            return entry ushr LENGTH_BITS
        }
        var code = 0
        var first = 0
        var index = 0
        for (length in 1..Deflate.LONGEST_CODE) {
            code = (code shl 1) or ((bits ushr (length - 1)) and 1)
            first = first shl 1
            if (code - first < counts[length]) {
                input.skip(length)
                return sorted[index + code - first]
            }
            index += counts[length]
            first += counts[length]
        }
        fail("a code that stands for nothing")
    }

    private companion object {
        const val QUICK_BITS = 10
        const val LENGTH_BITS = 4
    }
}

/** The codes for symbols by the [lengths] of their codes, with the first bit of each lowest. */
internal fun codesOf(lengths: IntArray): IntArray {
    val next = IntArray(Deflate.LONGEST_CODE + 2)
    for (length in lengths) if (length > 0) next[length + 1]++
    for (length in 1..Deflate.LONGEST_CODE) next[length + 1] = (next[length] + next[length + 1]) shl 1
    return IntArray(lengths.size) { symbol ->
        val length = lengths[symbol]
        if (length == 0) 0 else reversed(next[length]++, length)
    }
}

private fun reversed(code: Int, length: Int): Int {
    var result = 0
    for (bit in 0 until length) if (code ushr bit and 1 != 0) result = result or (1 shl (length - 1 - bit))
    return result
}
