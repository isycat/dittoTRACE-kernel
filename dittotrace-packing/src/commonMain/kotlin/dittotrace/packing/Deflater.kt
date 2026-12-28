package dittotrace.packing

/**
 * Packs [data] in blocks, each with the codes that suit it best. A quick one looks at fewer places for what was there before, which
 * takes less than half the time for files of text and makes them about a tenth larger.
 */
internal class Deflater(private val data: ByteArray, isQuick: Boolean = false) {
    private val out = Output(data.size / 2 + SMALL)
    private val bits = LowBits(out)
    private val copies = NearCopies(data, if (isQuick) FEW_TRIES else MOST_TRIES)
    private val goodLength = if (isQuick) FAIR_LENGTH else GOOD_LENGTH
    private val steps = IntArray(BLOCK_STEPS)
    private var stepCount = 0

    fun pack(): ByteArray {
        var at = 0
        do {
            val start = at
            at = collect(start)
            block(start, at, at == data.size)
        } while (at < data.size)
        bits.align()
        return out.bytes()
    }

    /** Collects the steps of one block from [start] on and gives the place after them: bytes, and copies as distance and length. */
    private fun collect(start: Int): Int {
        stepCount = 0
        var at = start
        var length = copies.find(at)
        var distance = copies.distance
        while (at < data.size && stepCount < BLOCK_STEPS) {
            val later = if (length in 1 until goodLength) copies.find(at + 1, length) else 0
            if (length == 0 || later > length) {
                steps[stepCount++] = data[at].toUByte().toInt()
                at++
                length = if (length == 0) copies.find(at) else later
            } else {
                steps[stepCount++] = (distance shl DISTANCE_SHIFT) or length
                at += length
                length = copies.find(at)
            }
            distance = copies.distance
        }
        return at
    }

    private fun block(start: Int, end: Int, isLast: Boolean) {
        val literalCounts = IntArray(Deflate.LITERAL_CODES)
        val distanceCounts = IntArray(Deflate.DISTANCE_CODES)
        literalCounts[Deflate.END_OF_BLOCK] = 1
        var extra = 0L
        for (i in 0 until stepCount) {
            val step = steps[i]
            val distance = step ushr DISTANCE_SHIFT
            if (distance == 0) {
                literalCounts[step]++
                continue
            }
            val length = LENGTH_CODES[step and LENGTH_MASK].toInt()
            val far = distanceCode(distance)
            literalCounts[Deflate.END_OF_BLOCK + 1 + length]++
            distanceCounts[far]++
            extra += Deflate.LENGTH_EXTRA[length] + Deflate.DISTANCE_EXTRA[far]
        }

        fun size(literals: IntArray, distances: IntArray): Long =
            extra + literalCounts.indices.sumOf { literalCounts[it].toLong() * literals[it] } +
                distanceCounts.indices.sumOf { distanceCounts[it].toLong() * distances[it] }
        val literals = codeLengths(literalCounts.withTwo(), Deflate.LONGEST_CODE)
        val distances = codeLengths(distanceCounts.withTwo(), Deflate.LONGEST_CODE)
        val header = CodeHeader(literals, distances)
        val own = size(literals, distances) + header.size
        val fixed = size(Deflate.FIXED_LITERALS, Deflate.FIXED_DISTANCES)
        val pieces = (end - start + LARGEST_STORED - 1) / LARGEST_STORED
        val last = if (isLast) 1 else 0
        when {
            end > start && (end - start) * Byte.SIZE_BITS.toLong() + pieces * STORED_HEAD < minOf(own, fixed) -> stored(start, end, last)
            fixed <= own -> {
                bits.put(last or (Deflate.FIXED shl 1), BLOCK_HEAD)
                coded(Deflate.FIXED_LITERALS, Deflate.FIXED_DISTANCES)
            }
            else -> {
                bits.put(last or (Deflate.DYNAMIC shl 1), BLOCK_HEAD)
                header.write(bits)
                coded(literals, distances)
            }
        }
    }

    private fun stored(start: Int, end: Int, last: Int) {
        for (from in start until end step LARGEST_STORED) {
            val length = minOf(LARGEST_STORED, end - from)
            bits.put(if (from + length == end) last else 0, BLOCK_HEAD)
            bits.align()
            out.putLittle(length, Short.SIZE_BYTES)
            out.putLittle(length.inv(), Short.SIZE_BYTES)
            out.put(data, from, length)
        }
    }

    private fun coded(literalLengths: IntArray, distanceLengths: IntArray) {
        val literals = codesOf(literalLengths)
        val distances = codesOf(distanceLengths)
        for (i in 0 until stepCount) {
            val distance = steps[i] ushr DISTANCE_SHIFT
            val length = steps[i] and LENGTH_MASK
            if (distance == 0) {
                bits.put(literals[length], literalLengths[length])
                continue
            }
            val code = LENGTH_CODES[length].toInt()
            val symbol = Deflate.END_OF_BLOCK + 1 + code
            bits.put(literals[symbol], literalLengths[symbol])
            bits.put(length - Deflate.LENGTH_BASE[code], Deflate.LENGTH_EXTRA[code])
            val far = distanceCode(distance)
            bits.put(distances[far], distanceLengths[far])
            bits.put(distance - Deflate.DISTANCE_BASE[far], Deflate.DISTANCE_EXTRA[far])
        }
        bits.put(literals[Deflate.END_OF_BLOCK], literalLengths[Deflate.END_OF_BLOCK])
    }

    private companion object {
        const val SMALL = 64
        const val BLOCK_STEPS = 1 shl 15
        const val DISTANCE_SHIFT = 9
        const val LENGTH_MASK = (1 shl DISTANCE_SHIFT) - 1
        const val BLOCK_HEAD = 3
        const val LARGEST_STORED = 0xFFFF

        /** The bits that a stored block needs beside its bytes, at most. */
        const val STORED_HEAD = 42L

        /** A copy this long is taken without a look for a longer one at the next byte. */
        const val GOOD_LENGTH = 32
        const val FAIR_LENGTH = 8

        /** How many places are looked at for a copy. */
        const val MOST_TRIES = 48
        const val FEW_TRIES = 4

        /** The code for each length of a copy. */
        val LENGTH_CODES = ByteArray(NearCopies.LONGEST + 1) { length ->
            Deflate.LENGTH_BASE.indexOfLast { it <= length }.toByte()
        }

        fun distanceCode(distance: Int): Int {
            val value = distance - 1
            if (value < 2) return value
            val top = Int.SIZE_BITS - 1 - value.countLeadingZeroBits()
            return 2 * top + ((value ushr (top - 1)) and 1)
        }
    }
}

/** These counts with at least two that are not zero, as a code for fewer symbols is not complete. */
private fun IntArray.withTwo(): IntArray {
    var missing = 2 - count { it > 0 }
    if (missing <= 0) return this
    return copyOf().also { counts ->
        for (at in counts.indices) {
            if (missing > 0 && counts[at] == 0) {
                counts[at] = 1
                missing--
            }
        }
    }
}

/** The lengths of the codes of a block as they are written before it, in codes of their own. */
private class CodeHeader(literals: IntArray, distances: IntArray) {
    private val literalCount = literals.indexOfLast { it > 0 } + 1
    private val distanceCount = distances.indexOfLast { it > 0 } + 1
    private val symbols = ArrayList<Int>()
    private val extras = ArrayList<Int>()

    init {
        val all = literals.copyOf(literalCount) + distances.copyOf(distanceCount)
        var at = 0
        while (at < all.size) {
            var end = at + 1
            while (end < all.size && all[end] == all[at]) end++
            run(all[at], end - at)
            at = end
        }
    }

    private val lengths: IntArray
    private val orderCount: Int

    init {
        val counts = IntArray(Deflate.ORDER.size)
        for (symbol in symbols) counts[symbol]++
        lengths = codeLengths(counts.withTwo(), LONGEST_ORDER_CODE)
        orderCount = maxOf(Deflate.LEAST_ORDER, Deflate.ORDER.indexOfLast { lengths[it] > 0 } + 1)
    }

    val size: Int get() = 2 * Deflate.COUNT_BITS + Deflate.ORDER_COUNT_BITS + Deflate.ORDER_BITS * orderCount +
        symbols.sumOf { lengths[it] + extraBits(it) }

    private fun run(value: Int, count: Int) {
        var left = count
        if (value != 0) {
            add(value, 0)
            left--
        }
        while (left >= SHORTEST_RUN) {
            val symbol = when {
                value != 0 -> Deflate.COPY_LAST
                left < Deflate.RUN_BASE.last() -> Deflate.FEW_ZEROS
                else -> Deflate.MANY_ZEROS
            }
            val base = Deflate.RUN_BASE[symbol - Deflate.COPY_LAST]
            val times = minOf(left, base + (1 shl extraBits(symbol)) - 1)
            add(symbol, times - base)
            left -= times
        }
        repeat(left) { add(value, 0) }
    }

    private fun add(symbol: Int, extra: Int) {
        symbols += symbol
        extras += extra
    }

    private fun extraBits(symbol: Int) = if (symbol < Deflate.COPY_LAST) 0 else Deflate.RUN_EXTRA[symbol - Deflate.COPY_LAST]

    fun write(bits: LowBits) {
        bits.put(literalCount - Deflate.LEAST_LITERALS, Deflate.COUNT_BITS)
        bits.put(distanceCount - 1, Deflate.COUNT_BITS)
        bits.put(orderCount - Deflate.LEAST_ORDER, Deflate.ORDER_COUNT_BITS)
        for (i in 0 until orderCount) bits.put(lengths[Deflate.ORDER[i]], Deflate.ORDER_BITS)
        val codes = codesOf(lengths)
        for ((i, symbol) in symbols.withIndex()) {
            bits.put(codes[symbol], lengths[symbol])
            bits.put(extras[i], extraBits(symbol))
        }
    }

    private companion object {
        const val LONGEST_ORDER_CODE = 7
        const val SHORTEST_RUN = 3
    }
}

/** Bits put one after the other from the lowest of each byte. */
private class LowBits(private val out: Output) {
    private var held = 0L
    private var count = 0

    fun put(value: Int, bits: Int) {
        held = held or (value.toLong() shl count)
        count += bits
        if (count >= Int.SIZE_BITS) {
            out.putInt(held.toInt())
            held = held ushr Int.SIZE_BITS
            count -= Int.SIZE_BITS
        }
    }

    /** Fills up the last byte with zeros. */
    fun align() {
        while (count > 0) {
            out.put(held.toByte())
            held = held ushr Byte.SIZE_BITS
            count -= Byte.SIZE_BITS
        }
        count = 0
    }
}

/** Finds where the bytes at a place were before, no further back than the format can say. */
private class NearCopies(private val data: ByteArray, private val mostTries: Int) {
    private val heads = IntArray(1 shl HASH_BITS) { -1 }
    private val chain = IntArray(minOf(data.size, WINDOW))
    private var inserted = 0

    /** How far back the last copy found is. */
    var distance = 0
        private set

    /** The length of the longest copy for the bytes at [at]; 0 where none is longer than [least]. */
    fun find(at: Int, least: Int = SHORTEST - 1): Int {
        insert(at)
        val room = minOf(LONGEST, data.size - at)
        if (room <= least) return 0
        var best = least
        var candidate = if (room < SHORTEST) -1 else heads[hash(at)]
        var tries = mostTries
        while (candidate >= maxOf(0, at - WINDOW) && tries-- > 0 && best < room) {
            if (data[candidate + best] == data[at + best]) {
                val length = common(candidate, at, room)
                // A copy of three bytes from far away takes more room than the bytes.
                if (length > best && (length > SHORTEST || at - candidate <= FAR)) {
                    best = length
                    distance = at - candidate
                }
            }
            val next = chain[candidate and (WINDOW - 1)]
            candidate = if (next < candidate) next else -1
        }
        return if (best > least) best else 0
    }

    private fun insert(end: Int) {
        val last = minOf(end, data.size - SHORTEST + 1)
        while (inserted < last) {
            val hash = hash(inserted)
            chain[inserted and (WINDOW - 1)] = heads[hash]
            heads[hash] = inserted++
        }
    }

    private fun common(before: Int, at: Int, most: Int): Int {
        var length = 0
        while (length < most && data[before + length] == data[at + length]) length++
        return length
    }

    private fun hash(at: Int): Int {
        val word = (data[at].toInt() shl 2 * Byte.SIZE_BITS) xor (data[at + 1].toInt() shl Byte.SIZE_BITS) xor data[at + 2].toInt()
        return (word * HASH_FACTOR) ushr (Int.SIZE_BITS - HASH_BITS)
    }

    companion object {
        const val LONGEST = 258
        private const val SHORTEST = 3
        private const val WINDOW = 1 shl 15
        private const val HASH_BITS = 15
        private const val HASH_FACTOR = -0x61c88647
        private const val FAR = 4096
    }
}
