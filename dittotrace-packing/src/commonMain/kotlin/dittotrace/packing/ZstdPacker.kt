package dittotrace.packing

/** Packs [data] into one frame: looks for bytes that were there before, and codes the rest and where it is with few bits. */
internal class ZstdPacker(private val data: ByteArray) {
    private val out = Output(data.size / 2 + HEADER)
    private val matches = MatchFinder(data)
    private val repeats = intArrayOf(1, 4, 8)

    fun pack(): ByteArray {
        out.putLittle(MAGIC, Int.SIZE_BYTES)
        out.put((SINGLE_SEGMENT or FOUR_BYTE_SIZE).toByte())
        out.putLittle(data.size, Int.SIZE_BYTES)
        var start = 0
        do {
            val end = minOf(start + LARGEST_BLOCK, data.size)
            block(start, end)
            start = end
        } while (start < data.size)
        return out.bytes()
    }

    private fun block(start: Int, end: Int) {
        val last = if (end == data.size) 1 else 0
        val before = repeats.copyOf()
        val packed = packed(start, end)
        if (packed != null && packed.size < end - start) {
            out.putLittle(last or (COMPRESSED shl 1) or (packed.size shl BLOCK_SIZE_SHIFT), BLOCK_HEADER)
            out.put(packed, 0, packed.size)
        } else {
            before.copyInto(repeats)
            out.putLittle(last or ((end - start) shl BLOCK_SIZE_SHIFT), BLOCK_HEADER)
            out.put(data, start, end - start)
        }
    }

    private fun packed(start: Int, end: Int): ByteArray? {
        if (end - start < SMALLEST_WORTH) return null
        val sequences = SequenceList()
        val literals = Output(end - start)
        var at = start
        var from = start
        while (at < end) {
            var length = matches.find(at, end, repeats[0])
            if (length < MatchFinder.SHORTEST) {
                at++
                continue
            }
            var offset = matches.offset
            val next = if (at + 1 < end) matches.find(at + 1, end, repeats[0]) else 0
            if (next > length + 1) {
                length = next
                offset = matches.offset
                at++
            }
            literals.put(data, from, at - from)
            sequences.add(at - from, length, offsetValue(offset, at - from))
            matches.insert(at, at + length)
            at += length
            from = at
        }
        literals.put(data, from, end - from)
        val block = Output(end - start)
        packLiterals(literals.bytes(), block)
        sequences.write(block)
        return block.bytes()
    }

    /** The number that stands for [offset]: one of the last three, or itself with three added. */
    private fun offsetValue(offset: Int, literals: Int): Int {
        val shift = if (literals == 0) 1 else 0
        val index = (shift until repeats.size).find { repeats[it] == offset }
        if (index == null) {
            repeats[2] = repeats[1]
            repeats[1] = repeats[0]
            repeats[0] = offset
            return offset + repeats.size
        }
        if (index > 0) {
            if (index > 1) repeats[2] = repeats[1]
            repeats[1] = repeats[0]
            repeats[0] = offset
        }
        return index + 1 - shift
    }

    private companion object {
        const val HEADER = 64
        const val MAGIC = -0x2D04AD8
        const val SINGLE_SEGMENT = 0x20
        const val FOUR_BYTE_SIZE = 0x80
        const val LARGEST_BLOCK = 1 shl 17
        const val COMPRESSED = 2
        const val BLOCK_SIZE_SHIFT = 3
        const val BLOCK_HEADER = 3
        const val SMALLEST_WORTH = 16
    }
}

internal fun Output.putLittle(value: Int, bytes: Int) = repeat(bytes) { put((value ushr (it * Byte.SIZE_BITS)).toByte()) }

/** Finds where the bytes at a place were before, by chains of the places whose next four bytes have one hash. */
private class MatchFinder(private val data: ByteArray) {
    private val heads = IntArray(1 shl HASH_BITS) { -1 }
    private val chain = IntArray(data.size)
    private var inserted = 0

    /** How far back the last match found is. */
    var offset = 0
        private set

    /** The length of the best match for the bytes at [at] that goes no further than [end]; 0 where there is none. */
    fun find(at: Int, end: Int, lastOffset: Int): Int {
        insert(inserted, at)
        if (at + SHORTEST > end) return 0
        var best = 0
        if (lastOffset <= at) {
            best = common(at - lastOffset, at, end)
            offset = lastOffset
        }
        var candidate = heads[hash(at)]
        var tries = MOST_TRIES
        while (candidate >= 0 && tries-- > 0 && at + best < end) {
            if (data[candidate + best] == data[at + best]) {
                val length = common(candidate, at, end)
                if (length > best) {
                    best = length
                    offset = at - candidate
                }
            }
            candidate = chain[candidate]
        }
        return if (best >= SHORTEST) best else 0
    }

    fun insert(from: Int, to: Int) {
        for (at in maxOf(from, inserted) until minOf(to, data.size - SHORTEST + 1)) {
            val hash = hash(at)
            chain[at] = heads[hash]
            heads[hash] = at
        }
        inserted = maxOf(inserted, to)
    }

    private fun common(before: Int, at: Int, end: Int): Int {
        var length = 0
        while (at + length < end && data[before + length] == data[at + length]) length++
        return length
    }

    private fun hash(at: Int): Int {
        val word = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8) or
            ((data[at + 2].toInt() and 0xFF) shl 16) or (data[at + 3].toInt() shl 24)
        return (word * -0x61c88647) ushr (Int.SIZE_BITS - HASH_BITS)
    }

    companion object {
        const val SHORTEST = 4
        private const val HASH_BITS = 16
        private const val MOST_TRIES = 24
    }
}

/** Bits put one after the other from the lowest of each byte, for a reader that starts at the end. */
private class BitWriter(private val out: Output) {
    private var pending = 0L
    private var count = 0

    fun put(value: Int, bits: Int) {
        pending = pending or ((value.toLong() and ((1L shl bits) - 1)) shl count)
        count += bits
        while (count >= Byte.SIZE_BITS) {
            out.put(pending.toByte())
            pending = pending ushr Byte.SIZE_BITS
            count -= Byte.SIZE_BITS
        }
    }

    /** Fills up the last byte with zeros. */
    fun align() {
        if (count > 0) put(0, Byte.SIZE_BITS - count)
    }

    /** Marks the end, which is where a reader starts. */
    fun close() {
        put(1, 1)
        align()
    }
}

/** The sequences of a block: how many literals there are, and what is then copied from where. */
private class SequenceList {
    private var literals = IntArray(START)
    private var lengths = IntArray(START)
    private var offsets = IntArray(START)
    private var size = 0

    fun add(literalCount: Int, length: Int, offset: Int) {
        if (size == literals.size) {
            literals = literals.copyOf(size * 2)
            lengths = lengths.copyOf(size * 2)
            offsets = offsets.copyOf(size * 2)
        }
        literals[size] = literalCount
        lengths[size] = length
        offsets[size++] = offset
    }

    fun write(out: Output) {
        when {
            size < ONE_BYTE -> out.put(size.toByte())
            size < LONG -> {
                out.put((ONE_BYTE + (size ushr Byte.SIZE_BITS)).toByte())
                out.put(size.toByte())
            }
            else -> {
                out.put(-1)
                out.putLittle(size - LONG, Short.SIZE_BYTES)
            }
        }
        if (size == 0) return
        val literalCodes = IntArray(size) { code(Sequences.LL_BASE, literals[it]) }
        val offsetCodes = IntArray(size) { Int.SIZE_BITS - 1 - offsets[it].countLeadingZeroBits() }
        val lengthCodes = IntArray(size) { code(Sequences.ML_BASE, lengths[it]) }
        val tables = listOf(
            Table.best(literalCodes, LL_DEFAULT, 6, 9),
            Table.best(offsetCodes, OF_DEFAULT, 5, 8),
            Table.best(lengthCodes, ML_DEFAULT, 6, 9),
        )
        out.put(tables.fold(0) { modes, table -> (modes shl 2) or table.mode }.shl(2).toByte())
        for (table in tables) out.put(table.header, 0, table.header.size)
        val (literalTable, offsetTable, lengthTable) = tables.map { it.states }
        val bits = BitWriter(out)
        for (n in size - 1 downTo 0) {
            if (n == size - 1) {
                lengthTable.start(lengthCodes[n])
                offsetTable.start(offsetCodes[n])
                literalTable.start(literalCodes[n])
            } else {
                offsetTable.put(offsetCodes[n], bits)
                lengthTable.put(lengthCodes[n], bits)
                literalTable.put(literalCodes[n], bits)
            }
            bits.put(literals[n] - Sequences.LL_BASE[literalCodes[n]], Sequences.LL_BITS[literalCodes[n]])
            bits.put(lengths[n] - Sequences.ML_BASE[lengthCodes[n]], Sequences.ML_BITS[lengthCodes[n]])
            bits.put(offsets[n] - (1 shl offsetCodes[n]), offsetCodes[n])
        }
        lengthTable.end(bits)
        offsetTable.end(bits)
        literalTable.end(bits)
        bits.close()
    }

    /** How the codes of one kind are written, and what a reader needs to know of it before. */
    private class Table(val mode: Int, val header: ByteArray, val states: StateCoder) {
        companion object {
            fun best(codes: IntArray, usual: IntArray, usualLog: Int, maxLog: Int): Table {
                val counts = IntArray(codes.max() + 1).also { for (code in codes) it[code]++ }
                if (counts.count { it > 0 } == 1) return Table(1, byteArrayOf(codes[0].toByte()), StateCoder.single(codes[0]))
                val isUsualPossible = counts.size <= usual.size
                val log = accuracy(codes.size, counts.count { it > 0 }, maxLog)
                val own = normalized(counts, codes.size, log)
                val header = Output(START).also { writeCounts(own, log, it) }.bytes()
                val ownSize = header.size * Byte.SIZE_BITS + cost(counts, own, log)
                if (isUsualPossible &&
                    cost(counts, usual, usualLog) <= ownSize
                ) {
                    return Table(0, ByteArray(0), StateCoder.of(usual, usualLog))
                }
                return Table(2, header, StateCoder.of(own, log))
            }

            /** About how many bits the symbols take that are there [counts] times, with these [shares] of the states. */
            private fun cost(counts: IntArray, shares: IntArray, log: Int): Int {
                var bits = 0
                for ((symbol, count) in counts.withIndex()) {
                    if (count == 0) continue
                    val share = maxOf(shares[symbol], -shares[symbol])
                    bits += count * (log - (Int.SIZE_BITS - 1 - share.countLeadingZeroBits()))
                }
                return bits
            }
        }
    }

    private companion object {
        const val START = 256
        const val ONE_BYTE = 128
        const val LONG = 0x7F00

        fun code(bases: IntArray, value: Int): Int {
            var code = minOf(value, bases.lastIndex)
            while (bases[code] > value) code--
            while (code < bases.lastIndex && bases[code + 1] <= value) code++
            return code
        }
    }
}

/** How many bits the states of a table should have for [total] symbols of [kinds] kinds. */
private fun accuracy(total: Int, kinds: Int, most: Int): Int {
    val fromTotal = Int.SIZE_BITS - 1 - total.countLeadingZeroBits() - 1
    val needed = Int.SIZE_BITS - kinds.countLeadingZeroBits()
    return maxOf(minOf(fromTotal, most), needed, SMALLEST_LOG).coerceAtMost(most)
}

private const val SMALLEST_LOG = 5

/** The [counts] of [total] symbols as shares of the states of a table: at least one for each that is there. */
private fun normalized(counts: IntArray, total: Int, log: Int): IntArray {
    val size = 1 shl log
    val shares = IntArray(counts.size) { if (counts[it] == 0) 0 else maxOf(1, (counts[it].toLong() * size / total).toInt()) }
    var left = size - shares.sum()
    while (left != 0) {
        val largest = shares.indices.maxBy { shares[it] }
        val change = if (left > 0) left else maxOf(left, -(shares[largest] / 2))
        shares[largest] += change
        left -= change
    }
    return shares
}

/** Writes the shares of a table in the way that [FseTable.read] reads them. */
private fun writeCounts(shares: IntArray, log: Int, out: Output) {
    val bits = BitWriter(out)
    bits.put(log - SMALLEST_LOG, LOG_BITS)
    var remaining = (1 shl log) + 1
    var threshold = 1 shl log
    var width = log + 1
    var symbol = 0
    while (remaining > 1) {
        val share = shares[symbol++]
        val most = 2 * threshold - 1 - remaining
        remaining -= share
        var value = share + 1
        if (value >= threshold) value += most
        bits.put(value, if (value < most) width - 1 else width)
        while (remaining < threshold) {
            width--
            threshold = threshold shr 1
        }
        if (share == 0) {
            var zeros = 0
            while (shares[symbol] == 0) {
                zeros++
                symbol++
            }
            repeat(zeros / ZERO_RUN) { bits.put(ZERO_RUN, 2) }
            bits.put(zeros % ZERO_RUN, 2)
        }
    }
    bits.align()
}

private const val LOG_BITS = 4

/** Symbols that are not there are counted up to this at a time. */
private const val ZERO_RUN = 3

/** Writes symbols as steps from state to state, so that a frequent symbol can take less than a bit. */
private class StateCoder(
    private val log: Int,
    private val states: IntArray,
    private val bitCosts: IntArray,
    private val starts: IntArray,
) {
    private var state = 0

    fun start(symbol: Int) {
        if (log == 0) return
        val count = (bitCosts[symbol] + (1 shl COST_SHIFT - 1)) ushr COST_SHIFT
        val value = (count shl COST_SHIFT) - bitCosts[symbol]
        state = states[(value ushr count) + starts[symbol]]
    }

    fun put(symbol: Int, bits: BitWriter) {
        if (log == 0) return
        val count = (state + bitCosts[symbol]) ushr COST_SHIFT
        bits.put(state, count)
        state = states[(state ushr count) + starts[symbol]]
    }

    fun end(bits: BitWriter) = bits.put(state, log)

    companion object {
        /** The bits a symbol takes are in the upper half of its cost, and which states take one less in the lower. */
        private const val COST_SHIFT = 16

        fun single(symbol: Int) = StateCoder(0, IntArray(0), IntArray(symbol + 1), IntArray(symbol + 1))

        fun of(shares: IntArray, log: Int): StateCoder {
            val size = 1 shl log
            val symbols = FseTable.of(shares, log).symbol
            val next = IntArray(shares.size + 1)
            for (symbol in shares.indices) next[symbol + 1] = next[symbol] + maxOf(shares[symbol], -shares[symbol])
            val states = IntArray(size)
            val bitCosts = IntArray(shares.size)
            val starts = IntArray(shares.size)
            for ((symbol, share) in shares.withIndex()) {
                val count = maxOf(share, -share)
                if (count == 0) continue
                val most = if (count == 1) log else log - (Int.SIZE_BITS - 1 - (count - 1).countLeadingZeroBits())
                bitCosts[symbol] = (most shl COST_SHIFT) - (count shl most)
                starts[symbol] = next[symbol] - count
            }
            for (at in 0 until size) states[next[symbols[at]]++] = size + at
            return StateCoder(log, states, bitCosts, starts)
        }
    }
}

/** Writes [literals] in Huffman codes where that saves anything. */
private fun packLiterals(literals: ByteArray, out: Output) {
    val counts = IntArray(256).also { for (b in literals) it[b.toUByte().toInt()]++ }
    val kinds = counts.count { it > 0 }
    if (literals.size > 1 && kinds == 1) {
        literalHeader(literals.size, 1, out)
        out.put(literals[0])
        return
    }
    val packed = if (literals.size < 64) null else huffman(literals, counts)
    if (packed == null || packed.size >= literals.size) {
        literalHeader(literals.size, 0, out)
        out.put(literals, 0, literals.size)
        return
    }
    val isSingle = literals.size < ONE_STREAM
    val index = SIZE_BITS.indexOfFirst { literals.size < 1 shl it }
    val bits = SIZE_BITS[index]
    val format = if (isSingle) 0L else index + 1L
    val header = 2L or (format shl 2) or (literals.size.toLong() shl 4) or (packed.size.toLong() shl (4 + bits))
    val headerBytes = (4 + 2 * bits) / Byte.SIZE_BITS
    for (k in 0 until headerBytes) out.put((header ushr (k * Byte.SIZE_BITS)).toByte())
    out.put(packed, 0, packed.size)
}

/** The bits that the two sizes of packed literals can have. */
private val SIZE_BITS = intArrayOf(10, 14, 18)

private const val ONE_STREAM = 256

private fun literalHeader(size: Int, type: Int, out: Output) {
    val bytes = if (size < 32) {
        1
    } else if (size < 4096) {
        2
    } else {
        3
    }
    val format = if (bytes == 1) 0 else 2 * bytes - 3
    val sizeShift = if (bytes == 1) 3 else 4
    out.putLittle(type or (format shl 2) or (size shl sizeShift), bytes)
}

/** The codes for [literals] and these in one stream or in four; null where the codes cannot be described. */
private fun huffman(literals: ByteArray, counts: IntArray): ByteArray? {
    val lengths = codeLengths(counts)
    val longest = lengths.max()
    val out = Output(literals.size)
    val weights = IntArray(lengths.indexOfLast { it > 0 }) { if (lengths[it] == 0) 0 else longest + 1 - lengths[it] }
    if (!writeWeights(weights, out)) return null
    val codes = HuffmanCodes(lengths, longest)
    if (literals.size < ONE_STREAM) {
        codes.stream(literals, 0, literals.size).let { out.put(it, 0, it.size) }
        return out.bytes()
    }
    val quarter = (literals.size + STREAMS - 1) / STREAMS
    val streams = List(STREAMS) { codes.stream(literals, it * quarter, minOf((it + 1) * quarter, literals.size)) }
    for (stream in streams.dropLast(1)) out.putLittle(stream.size, 2)
    for (stream in streams) out.put(stream, 0, stream.size)
    return out.bytes()
}

private const val STREAMS = 4

/** Codes of the given [lengths], of which the longest come first in the order of their values. */
private class HuffmanCodes(private val lengths: IntArray, longest: Int) {
    private val codes = IntArray(lengths.size)

    init {
        var first = 0
        for (length in longest downTo 1) {
            var code = first
            for (symbol in lengths.indices) if (lengths[symbol] == length) codes[symbol] = code++
            first = code shr 1
        }
    }

    /** The codes of [literals] between two places, the last first. */
    fun stream(literals: ByteArray, from: Int, to: Int): ByteArray {
        val part = Output(to - from + 1)
        val bits = BitWriter(part)
        for (at in to - 1 downTo from) literals[at].toUByte().toInt().let { bits.put(codes[it], lengths[it]) }
        bits.close()
        return part.bytes()
    }
}

/** The lengths of the codes for symbols that are there [counts] times: none longer than [longest] bits. */
internal fun codeLengths(counts: IntArray, longest: Int = LONGEST_CODE): IntArray {
    var weights = counts
    while (true) {
        val lengths = freeCodeLengths(weights)
        if (lengths.max() <= longest) return lengths
        weights = IntArray(weights.size) { if (weights[it] == 0) 0 else weights[it] / 2 + 1 }
    }
}

private const val LONGEST_CODE = 11

private fun freeCodeLengths(counts: IntArray): IntArray {
    val symbols = counts.indices.filter { counts[it] > 0 }.sortedBy { counts[it] }
    val sizes = LongArray(symbols.size * 2)
    val parents = IntArray(symbols.size * 2)
    symbols.forEachIndexed { index, symbol -> sizes[index] = counts[symbol].toLong() }
    var leaf = 0
    var node = symbols.size
    var end = symbols.size

    fun smallest(): Int = if (leaf < symbols.size && (node == end || sizes[leaf] <= sizes[node])) leaf++ else node++
    repeat(symbols.size - 1) {
        val a = smallest()
        val b = smallest()
        sizes[end] = sizes[a] + sizes[b]
        parents[a] = end
        parents[b] = end++
    }
    val depths = IntArray(end)
    for (at in end - 2 downTo 0) depths[at] = depths[parents[at]] + 1
    return IntArray(counts.size).also { for ((index, symbol) in symbols.withIndex()) it[symbol] = depths[index] }
}

/** Writes the [weights] of codes, of which the reader works out the last itself; false where there is no way to. */
private fun writeWeights(weights: IntArray, out: Output): Boolean {
    val canBePlain = weights.size <= MOST_WEIGHTS
    val packed = packedWeights(weights)?.takeIf { it.size < MOST_WEIGHTS && !(canBePlain && it.size >= (weights.size + 1) / 2) }
    if (packed != null) {
        out.put(packed.size.toByte())
        out.put(packed, 0, packed.size)
        return true
    }
    if (!canBePlain) return false
    out.put((MOST_WEIGHTS - 1 + weights.size).toByte())
    for (at in weights.indices step 2) {
        val pair = (weights[at] shl 4) or (weights.getOrNull(at + 1) ?: 0)
        out.put(pair.toByte())
    }
    return true
}

/** So many weights can be written as they are, and fewer bytes than that for packed ones. */
private const val MOST_WEIGHTS = 128

private fun packedWeights(weights: IntArray): ByteArray? {
    val counts = IntArray(weights.max() + 1).also { for (weight in weights) it[weight]++ }
    if (weights.size <= 2 || counts.count { it > 0 } < 2) return null
    val log = minOf(accuracy(weights.size, counts.count { it > 0 }, 6), 6)
    val shares = normalized(counts, weights.size, log)
    val out = Output(weights.size)
    writeCounts(shares, log, out)
    val coders = List(2) { StateCoder.of(shares, log) }
    val bits = BitWriter(out)
    for (at in weights.indices.reversed()) {
        val coder = coders[at % 2]
        if (at >= weights.size - 2) coder.start(weights[at]) else coder.put(weights[at], bits)
    }
    coders[1].end(bits)
    coders[0].end(bits)
    bits.close()
    return out.bytes()
}
