package dittotrace.packing

/** The data cannot be what a packer made. */
class PackingError(message: String) : Exception(message)

internal fun fail(message: String): Nothing = throw PackingError(message)

internal inline fun ensure(condition: Boolean, message: () -> String) {
    if (!condition) fail(message())
}

/**
 * Zstandard (RFC 8878) without dictionaries: frames of raw, run-length and compressed blocks, with literals in Huffman codes
 * and sequences in finite state entropy codes. Checksums of frames are not checked.
 */
object Zstd {
    /** The bytes the frames of [data] decompress to; [size], where known, sizes the output at once. */
    fun unpack(data: ByteArray, size: Int = data.size * GUESS): ByteArray {
        val out = Output(maxOf(size, MIN_BUFFER))
        var at = 0
        while (at < data.size) {
            val magic = le(data, at, Int.SIZE_BYTES)
            at += Int.SIZE_BYTES
            at = when {
                magic == MAGIC -> Frame(data, at, out).read()
                magic and SKIPPABLE_MASK == SKIPPABLE -> at + Int.SIZE_BYTES + le(data, at, Int.SIZE_BYTES).toInt()
                else -> fail("not a zstandard frame")
            }
        }
        return out.bytes()
    }

    /** A frame that holds [data], in fewer bytes where there is anything to save. */
    fun pack(data: ByteArray): ByteArray = ZstdPacker(data).pack()

    /** [n] bytes of [data] from [at], little-endian. */
    internal fun le(data: ByteArray, at: Int, n: Int): Long {
        ensure(at >= 0 && at + n <= data.size) { "compressed data ends early" }
        return (0 until n).fold(0L) { value, k -> value or ((data[at + k].toLong() and BYTE.toLong()) shl (Byte.SIZE_BITS * k)) }
    }

    private const val GUESS = 4
    private const val MIN_BUFFER = 16
    private const val MAGIC = 0xFD2FB528L
    private const val SKIPPABLE = 0x184D2A50L
    private const val SKIPPABLE_MASK = 0xFFFFFFF0L
}

/** One frame: its header, then its blocks, each decoded onto [out]; tables and offsets carry from block to block. */
private class Frame(private val data: ByteArray, private var at: Int, private val out: Output) {
    private val repeats = intArrayOf(1, 4, 8)
    private var huffman: HuffmanTable? = null
    private val tables = arrayOfNulls<FseTable>(Kind.entries.size)

    /** Reads the frame, returning where the data after it starts. */
    fun read(): Int {
        val descriptor = byte(at++)
        ensure(descriptor and RESERVED_BIT == 0) { "a zstandard frame with its reserved bit set" }
        ensure(descriptor and DICTIONARY_BITS == 0) { "a zstandard frame that needs a dictionary" }
        val singleSegment = descriptor and SINGLE_SEGMENT_BIT != 0
        if (!singleSegment) at++
        at += when (descriptor ushr SIZE_FLAG_SHIFT) {
            0 -> if (singleSegment) 1 else 0
            1 -> Short.SIZE_BYTES
            2 -> Int.SIZE_BYTES
            else -> Long.SIZE_BYTES
        }
        do {
            val header = Zstd.le(data, at, BLOCK_HEADER).toInt()
            at += BLOCK_HEADER
            block(header ushr BLOCK_TYPE_BITS, header ushr 1 and BLOCK_TYPE_MASK)
        } while (header and 1 == 0)
        if (descriptor and CHECKSUM_BIT != 0) at += Int.SIZE_BYTES
        return at
    }

    private fun block(size: Int, type: Int) {
        when (type) {
            RAW_BLOCK -> out.put(data, at, size).also { at += size }
            RLE_BLOCK -> data[at++].let { b -> repeat(size) { out.put(b) } }
            COMPRESSED_BLOCK -> {
                ensure(at + size <= data.size) { "zstandard data ends early" }
                val literals = Literals(data, at, huffman)
                huffman = literals.table
                sequences(literals.end, at + size, literals.bytes)
                at += size
            }
            else -> fail("a zstandard block of a reserved type")
        }
    }

    private fun byte(i: Int): Int = Zstd.le(data, i, 1).toInt()

    private fun sequences(start: Int, end: Int, literals: ByteArray) {
        var p = start
        val b0 = byte(p++)
        val count = when {
            b0 < ONE_BYTE_COUNT -> b0
            b0 < LONG_COUNT -> ((b0 - ONE_BYTE_COUNT) shl Byte.SIZE_BITS) + byte(p++)
            else -> byte(p++) + (byte(p++) shl Byte.SIZE_BITS) + LONG_COUNT_BASE
        }
        if (count == 0) return out.put(literals, 0, literals.size)
        val modes = byte(p++)
        for (kind in Kind.entries) {
            val mode = modes ushr kind.modeShift and MODE_MASK
            tables[kind.ordinal] = when (mode) {
                PREDEFINED -> kind.predefined
                RLE_TABLE -> FseTable.rle(byte(p++))
                FSE_TABLE -> FseTable.read(data, p, kind.maxLog, kind.maxSymbol).let { (table, used) -> table.also { p += used } }
                else -> tables[kind.ordinal] ?: fail("zstandard sequences that reuse a table before any is given")
            }
        }
        Sequences(tables.map { it!! }, BackwardBits(data, p, end), literals, out, repeats).run(count)
    }
}

/** The sequences of a block: each copies literals, then a match from the output so far, at an offset with repeats. */
internal class Sequences(
    tables: List<FseTable>,
    private val bits: BackwardBits,
    private val literals: ByteArray,
    private val out: Output,
    private val repeats: IntArray,
) {
    private val ll = tables[Kind.LITERALS.ordinal]
    private val of = tables[Kind.OFFSETS.ordinal]
    private val ml = tables[Kind.MATCHES.ordinal]

    fun run(count: Int) {
        var llState = bits.read(ll.log)
        var ofState = bits.read(of.log)
        var mlState = bits.read(ml.log)
        var literal = 0
        for (n in 0 until count) {
            val (ofCode, mlCode, llCode) = Triple(of.symbol[ofState], ml.symbol[mlState], ll.symbol[llState])
            ensure(ofCode < MAX_OFFSET_CODE && mlCode < ML_BASE.size && llCode < LL_BASE.size) { "a zstandard code out of range" }
            val offsetValue = (1 shl ofCode) + bits.read(ofCode)
            val matchLength = ML_BASE[mlCode] + bits.read(ML_BITS[mlCode])
            val literalLength = LL_BASE[llCode] + bits.read(LL_BITS[llCode])
            if (n != count - 1) {
                llState = ll.next(llState, bits)
                mlState = ml.next(mlState, bits)
                ofState = of.next(ofState, bits)
            }
            val offset = offset(offsetValue, literalLength)
            out.put(literals, literal, literalLength)
            literal += literalLength
            out.copy(offset, matchLength)
        }
        out.put(literals, literal, literals.size - literal)
    }

    /** The offset [value] stands for, the repeated offsets updated as RFC 8878 says. */
    private fun offset(value: Int, literalLength: Int): Int {
        if (value > REPEAT_CODES) {
            val offset = value - REPEAT_CODES
            repeats[2] = repeats[1]
            repeats[1] = repeats[0]
            repeats[0] = offset
            return offset
        }
        val index = value - 1 + if (literalLength == 0) 1 else 0
        if (index == 0) return repeats[0]
        val offset = if (index < REPEAT_CODES) repeats[index] else repeats[0] - 1
        if (index > 1) repeats[2] = repeats[1]
        repeats[1] = repeats[0]
        repeats[0] = offset
        return offset
    }

    companion object {
        const val MAX_OFFSET_CODE = 31
        const val REPEAT_CODES = 3
        const val LL_DIRECT = 16
        const val ML_DIRECT = 32
        const val MIN_MATCH = 3
        val LL_BASE = IntArray(LL_DIRECT) { it } +
            intArrayOf(16, 18, 20, 22, 24, 28, 32, 40, 48, 64, 128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536)
        val LL_BITS = IntArray(LL_DIRECT) + intArrayOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        val ML_BASE = IntArray(ML_DIRECT) { it + MIN_MATCH } +
            intArrayOf(35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027, 2051, 4099, 8195, 16387, 32771, 65539)
        val ML_BITS = IntArray(ML_DIRECT) + intArrayOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
    }
}

/**
 * The three codes a sequence is made of, in the order a block's modes byte gives their tables: each its limits, where
 * its mode sits in that byte, and the distribution RFC 8878 predefines for it.
 */
private enum class Kind(val maxLog: Int, val maxSymbol: Int, val modeShift: Int, distribution: IntArray, log: Int) {
    LITERALS(LL_MAX_LOG, LL_MAX_SYMBOL, LL_MODE_SHIFT, LL_DEFAULT, LL_DEFAULT_LOG),
    OFFSETS(OF_MAX_LOG, OF_MAX_SYMBOL, OF_MODE_SHIFT, OF_DEFAULT, OF_DEFAULT_LOG),
    MATCHES(ML_MAX_LOG, ML_MAX_SYMBOL, ML_MODE_SHIFT, ML_DEFAULT, ML_DEFAULT_LOG),
    ;

    val predefined: FseTable = FseTable.of(distribution, log)
}

/**
 * A block's literals section read from [at]: raw, one byte repeated, or Huffman-coded in one stream or four, with a new
 * [table] or the [previous] block's; its [bytes], and where the sequences after it start, [end].
 */
private class Literals(data: ByteArray, at: Int, previous: HuffmanTable?) {
    val bytes: ByteArray
    val end: Int
    var table: HuffmanTable? = previous
        private set

    init {
        val b0 = data[at].toInt() and BYTE
        val type = b0 and TYPE_MASK
        val format = b0 ushr TYPE_BITS and TYPE_MASK
        if (type == RAW || type == RLE) {
            val header = when (format) {
                1 -> 2
                FORMAT_LONG -> HEADER_LONG
                else -> 1
            }
            val regenerated = (Zstd.le(data, at, header) ushr (if (header == 1) SHORT_SHIFT else LONG_SHIFT)).toInt()
            val start = at + header
            bytes = if (type == RAW) data.copyOfRange(start, start + regenerated) else ByteArray(regenerated) { data[start] }
            end = if (type == RAW) start + regenerated else start + 1
        } else {
            val (header, bits) = SIZES[format]
            val value = Zstd.le(data, at, header) ushr LONG_SHIFT
            val mask = (1L shl bits) - 1
            val regenerated = (value and mask).toInt()
            val compressed = (value ushr bits and mask).toInt()
            val start = at + header
            var streams = start
            if (type == COMPRESSED) {
                val (read, used) = HuffmanTable.read(data, start)
                table = read
                streams += used
            }
            val huffman = table ?: fail("zstandard literals that reuse a Huffman table before any is given")
            bytes = huffman.decode(data, streams until start + compressed, regenerated, four = format != 0)
            end = start + compressed
        }
    }

    private companion object {
        const val TYPE_BITS = 2
        const val TYPE_MASK = 3
        const val RAW = 0
        const val RLE = 1
        const val COMPRESSED = 2
        const val FORMAT_LONG = 3
        const val HEADER_LONG = 3
        const val SHORT_SHIFT = 3
        const val LONG_SHIFT = 4

        /** A Huffman-coded section's header bytes, and the bits of each size in it, by its size format. */
        val SIZES = listOf(3 to 10, 3 to 10, 4 to 14, 5 to 18)
    }
}

/**
 * Bits read from the end of [data]'s span [start] until [end] towards its start, as zstandard writes its entropy-coded
 * streams: the last byte's highest set bit marks where they begin. Bits before the span's start read as zeros, and
 * [overrun] says whether any were.
 */
internal class BackwardBits(private val data: ByteArray, private val start: Int, end: Int) {
    private var position: Int

    init {
        ensure(end > start && end <= data.size) { "an empty zstandard bitstream" }
        val last = data[end - 1].toInt() and BYTE
        ensure(last != 0) { "a zstandard bitstream without its end mark" }
        position = (end - start - 1) * Byte.SIZE_BITS + (Int.SIZE_BITS - 1 - last.countLeadingZeroBits())
    }

    val overrun: Boolean get() = position < 0

    fun read(n: Int): Int = peek(n).also { position -= n }

    fun peek(n: Int): Int {
        val from = position - n
        return when {
            n == 0 || position <= 0 -> 0
            from >= 0 -> bits(from, n)
            else -> bits(0, position) shl -from
        }
    }

    fun skip(n: Int) {
        position -= n
    }

    private fun bits(from: Int, n: Int): Int {
        val first = from ushr BYTE_SHIFT
        val last = (from + n - 1) ushr BYTE_SHIFT
        var value = 0L
        for (k in first..last) value = value or ((data[start + k].toLong() and BYTE.toLong()) shl (Byte.SIZE_BITS * (k - first)))
        return ((value ushr (from and BIT_IN_BYTE)) and ((1L shl n) - 1)).toInt()
    }
}

/** A finite state entropy decoding table: for each state its symbol, the bits to read and the base of the next state. */
internal class FseTable(val log: Int, val symbol: IntArray, private val bits: IntArray, private val base: IntArray) {
    fun next(state: Int, input: BackwardBits): Int = base[state] + input.read(bits[state])

    companion object {
        fun rle(symbol: Int) = FseTable(0, intArrayOf(symbol), intArrayOf(0), intArrayOf(0))

        /** The table of the normalised [counts], -1 for "less than one", at accuracy [log]. */
        fun of(counts: IntArray, log: Int): FseTable {
            val size = 1 shl log
            val symbols = IntArray(size)
            val next = IntArray(counts.size)
            var high = size
            counts.forEachIndexed { s, c ->
                if (c == -1) {
                    symbols[--high] = s
                    next[s] = 1
                }
            }
            val step = (size ushr 1) + (size ushr SPREAD_SHIFT) + SPREAD_ADD
            var pos = 0
            counts.forEachIndexed { s, c ->
                if (c > 0) next[s] = c
                repeat(maxOf(c, 0)) {
                    symbols[pos] = s
                    do pos = (pos + step) and (size - 1) while (pos >= high)
                }
            }
            ensure(pos == 0) { "a zstandard table whose counts do not fill it" }
            val bits = IntArray(size)
            val base = IntArray(size)
            for (i in 0 until size) {
                val state = next[symbols[i]]++
                bits[i] = log - (Int.SIZE_BITS - 1 - state.countLeadingZeroBits())
                base[i] = (state shl bits[i]) - size
            }
            return FseTable(log, symbols, bits, base)
        }

        /** The table described at [at] in [data], at most [maxLog] accurate, of symbols to [maxSymbol]; and the bytes it took. */
        fun read(data: ByteArray, at: Int, maxLog: Int, maxSymbol: Int): Pair<FseTable, Int> {
            val input = ForwardBits(data, at)
            val log = input.read(LOG_BITS) + MIN_LOG
            ensure(log <= maxLog) { "a zstandard table more accurate than allowed" }
            var remaining = 1 shl log
            val counts = IntArray(maxSymbol + 1)
            var symbol = 0
            while (remaining > 0 && symbol <= maxSymbol) {
                val count = input.count(remaining)
                remaining -= if (count < 0) -count else count
                counts[symbol++] = count
                if (count == 0) symbol = zeros(input, counts, symbol)
            }
            ensure(remaining == 0) { "a zstandard table whose counts do not add up" }
            return of(counts.copyOf(symbol), log) to input.bytesUsed
        }

        /** The run of symbols with no count after one, as two-bit flags give it; the symbol after the run. */
        private fun zeros(input: ForwardBits, counts: IntArray, from: Int): Int {
            var symbol = from
            do {
                val run = input.read(2)
                repeat(run) { if (symbol < counts.size) counts[symbol++] = 0 }
            } while (run == LONG_ZERO_RUN)
            return symbol
        }

        private const val LOG_BITS = 4
        private const val MIN_LOG = 5
        private const val LONG_ZERO_RUN = 3
        private const val SPREAD_SHIFT = 3
        private const val SPREAD_ADD = 3
    }
}

/** Bits read least significant first from [at], as an FSE table description packs them. */
private class ForwardBits(private val data: ByteArray, private val at: Int) {
    private var bit = 0

    val bytesUsed: Int get() = (bit + BIT_IN_BYTE) ushr BYTE_SHIFT

    fun read(n: Int): Int {
        var value = 0
        for (k in 0 until n) {
            val i = bit + k
            ensure(at + (i ushr BYTE_SHIFT) < data.size) { "zstandard data ends early" }
            value = value or (((data[at + (i ushr BYTE_SHIFT)].toInt() ushr (i and BIT_IN_BYTE)) and 1) shl k)
        }
        bit += n
        return value
    }

    /** One symbol's count, as many bits as [remaining] calls for, the smaller values one bit shorter. */
    fun count(remaining: Int): Int {
        val n = Int.SIZE_BITS - (remaining + 1).countLeadingZeroBits()
        var value = read(n)
        val lower = (1 shl (n - 1)) - 1
        val threshold = (1 shl n) - 1 - (remaining + 1)
        if (value and lower < threshold) {
            bit--
            value = value and lower
        } else if (value > lower) {
            value -= threshold
        }
        return value - 1
    }
}

/** A Huffman table of literals: for each [maxBits]-bit prefix its symbol and the bits its code takes. */
internal class HuffmanTable(private val maxBits: Int, private val symbols: ByteArray, private val lengths: ByteArray) {
    /** [count] literals from one stream, or [four], as the block's literals section holds them in [span]. */
    fun decode(data: ByteArray, span: IntRange, count: Int, four: Boolean): ByteArray {
        val out = ByteArray(count)
        if (!four) {
            stream(BackwardBits(data, span.first, span.last + 1), out, 0 until count)
            return out
        }
        val each = (count + STREAMS - 1) / STREAMS
        var from = span.first + JUMP_TABLE
        for (k in 0 until STREAMS) {
            val size = if (k <
                STREAMS - 1
            ) {
                Zstd.le(data, span.first + Short.SIZE_BYTES * k, Short.SIZE_BYTES).toInt()
            } else {
                span.last + 1 - from
            }
            stream(BackwardBits(data, from, from + size), out, k * each until minOf((k + 1) * each, count))
            from += size
        }
        return out
    }

    private fun stream(bits: BackwardBits, out: ByteArray, into: IntRange) {
        for (i in into) {
            val prefix = bits.peek(maxBits)
            out[i] = symbols[prefix]
            bits.skip(lengths[prefix].toInt())
        }
    }

    companion object {
        /** The table described at [at] in [data], and the bytes the description took. */
        fun read(data: ByteArray, at: Int): Pair<HuffmanTable, Int> {
            val header = data[at].toInt() and BYTE
            if (header >= DIRECT) {
                val count = header - DIRECT + 1
                val weights = IntArray(count) { k ->
                    val b = data[at + 1 + k / 2].toInt() and BYTE
                    if (k % 2 == 0) b ushr NIBBLE else b and NIBBLE_MASK
                }
                return build(weights) to 1 + (count + 1) / 2
            }
            val (table, tableBytes) = FseTable.read(data, at + 1, MAX_WEIGHT_LOG, MAX_WEIGHT_SYMBOL)
            return build(weights(table, BackwardBits(data, at + 1 + tableBytes, at + 1 + header))) to 1 + header
        }

        /** The weights two interleaved FSE states give, until the stream runs out. */
        private fun weights(table: FseTable, bits: BackwardBits): IntArray {
            val found = ArrayList<Int>()
            val states = intArrayOf(bits.read(table.log), bits.read(table.log))
            var turn = 0
            while (found.size < MAX_WEIGHTS) {
                found += table.symbol[states[turn]]
                states[turn] = table.next(states[turn], bits)
                turn = 1 - turn
                if (bits.overrun) {
                    found += table.symbol[states[turn]]
                    break
                }
            }
            return found.toIntArray()
        }

        private fun build(given: IntArray): HuffmanTable {
            val total = given.sumOf { if (it > 0) 1 shl (it - 1) else 0 }
            ensure(total > 0) { "a zstandard Huffman table with no codes" }
            val maxBits = Int.SIZE_BITS - total.countLeadingZeroBits()
            val left = (1 shl maxBits) - total
            ensure(left and (left - 1) == 0 && maxBits <= MAX_CODE_BITS) { "a zstandard Huffman table that does not complete" }
            val weights = given + (Int.SIZE_BITS - left.countLeadingZeroBits())
            val starts = IntArray(maxBits + 2)
            var next = 0
            for (w in 1..maxBits) {
                starts[w] = next
                next += weights.count { it == w } shl (w - 1)
            }
            val symbols = ByteArray(1 shl maxBits)
            val lengths = ByteArray(1 shl maxBits)
            weights.forEachIndexed { s, w ->
                if (w == 0) return@forEachIndexed
                val span = (1 shl w) ushr 1
                symbols.fill(s.toByte(), starts[w], starts[w] + span)
                lengths.fill((maxBits + 1 - w).toByte(), starts[w], starts[w] + span)
                starts[w] += span
            }
            return HuffmanTable(maxBits, symbols, lengths)
        }

        private const val STREAMS = 4
        private const val JUMP_TABLE = 6
        private const val DIRECT = 128
        private const val NIBBLE = 4
        private const val NIBBLE_MASK = 15
        private const val MAX_WEIGHT_LOG = 6
        private const val MAX_WEIGHT_SYMBOL = 255
        private const val MAX_WEIGHTS = 255
        private const val MAX_CODE_BITS = 11
    }
}

private const val BYTE = 255
private const val BYTE_SHIFT = 3
private const val BIT_IN_BYTE = 7
private const val BLOCK_HEADER = 3
private const val BLOCK_TYPE_BITS = 3
private const val BLOCK_TYPE_MASK = 3
private const val RAW_BLOCK = 0
private const val RLE_BLOCK = 1
private const val COMPRESSED_BLOCK = 2
private const val RESERVED_BIT = 8
private const val DICTIONARY_BITS = 3
private const val SINGLE_SEGMENT_BIT = 32
private const val CHECKSUM_BIT = 4
private const val SIZE_FLAG_SHIFT = 6
private const val ONE_BYTE_COUNT = 128
private const val LONG_COUNT = 255
private const val LONG_COUNT_BASE = 0x7F00
private const val MODE_MASK = 3
private const val PREDEFINED = 0
private const val RLE_TABLE = 1
private const val FSE_TABLE = 2
private const val LL_MAX_LOG = 9
private const val LL_MAX_SYMBOL = 35
private const val LL_MODE_SHIFT = 6
private const val LL_DEFAULT_LOG = 6
private const val OF_MAX_LOG = 8
private const val OF_MAX_SYMBOL = 31
private const val OF_MODE_SHIFT = 4
private const val OF_DEFAULT_LOG = 5
private const val ML_MAX_LOG = 9
private const val ML_MAX_SYMBOL = 52
private const val ML_MODE_SHIFT = 2
private const val ML_DEFAULT_LOG = 6
internal val LL_DEFAULT =
    intArrayOf(4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1)
internal val OF_DEFAULT = intArrayOf(1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1)
internal val ML_DEFAULT = intArrayOf(
    1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
    1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1,
)
