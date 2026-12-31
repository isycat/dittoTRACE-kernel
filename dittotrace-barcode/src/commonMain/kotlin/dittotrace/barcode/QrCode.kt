package dittotrace.barcode

import kotlin.math.abs

/** A square code of up to 177 modules a side. */
fun qrCode(text: String, redundancy: Redundancy): Code {
    if (text.isEmpty()) return Code.Refused(Code.Reason.EMPTY)
    val bytes = text.utf8Bytes()
    val dataSizes = DATA_SIZES[redundancy.ordinal]
    if (bytes.size * QrLimits.FEWEST_BITS > dataSizes.last() * BYTE) return Code.Refused(Code.Reason.TOO_LONG)
    val charset = if (text.isAscii) null else UTF8_CHARSET
    for ((versions, heads) in QrLimits.HEADS) {
        val written = QrText(bytes, heads, charset)
        val version = versions.firstOrNull { dataSizes[it - 1] * BYTE >= written.size } ?: continue
        val data = padded(written, dataSizes[version - 1])
        return drawn(version, redundancy, withChecks(data, version, BLOCKS[redundancy.ordinal][version - 1]))
    }
    return Code.Refused(Code.Reason.TOO_LONG)
}

/** The bytes of the text and what fills up to [size] of them. */
private fun padded(text: QrText, size: Int): IntArray {
    val bits = Bits()
    text.writeTo(bits)
    bits.add(0, minOf(QrLimits.END_BITS, size * BYTE - bits.size))
    val used = (bits.size + BYTE - 1) / BYTE
    return bits.bytes(size).also { bytes -> for (i in used until size) bytes[i] = fillByte(i - used) }
}

/** What stands after the text, two values by turns. */
internal fun fillByte(index: Int): Int = if (index % 2 == 0) EVEN_FILL else ODD_FILL

private const val EVEN_FILL = 0xec
private const val ODD_FILL = 0x11

/** The data in [blocks] blocks, each with check bytes, all of them mixed. */
private fun withChecks(data: IntArray, version: Int, blocks: Int): IntArray {
    val total = totalBytes(version)
    val checkSize = (total - data.size) / blocks
    val short = data.size / blocks
    val shortBlocks = blocks - data.size % blocks
    val coder = ReedSolomon(QR_POLYNOMIAL, checkSize, 0)
    val mixed = IntArray(total)
    var start = 0
    for (block in 0 until blocks) {
        val length = if (block < shortBlocks) short else short + 1
        val own = data.copyOfRange(start, start + length)
        for (i in 0 until short) mixed[i * blocks + block] = own[i]
        if (length > short) mixed[short * blocks + block - shortBlocks] = own[short]
        coder.checkBytes(own).forEachIndexed { i, check -> mixed[data.size + i * blocks + block] = check }
        start += length
    }
    return mixed
}

/** How many bytes a code of [version] has room for, beside its marks. */
private fun totalBytes(version: Int): Int {
    val marks = if (version == 1) 0 else version / QrLimits.VERSIONS_PER_MARK + 2
    val taken = if (version == 1) 0 else (25 * marks - 10) * marks - 55
    val named = if (version >= QrLimits.FIRST_NAMED) 2 * VERSION_BITS else 0
    val withoutMarks = (16 * version + 128) * version + 64
    return (withoutMarks - taken - named) / BYTE
}

private fun drawn(version: Int, redundancy: Redundancy, bytes: IntArray): Modules {
    val size = version * 4 + 17
    val grid = QrGrid(size)
    grid.drawTiming(TIMING)
    val far = size - 1 - FINDER_CENTER
    grid.drawFinder(FINDER_CENTER, FINDER_CENTER)
    grid.drawFinder(far, FINDER_CENTER)
    grid.drawFinder(FINDER_CENTER, far)
    drawAlignments(grid, version)
    drawFormat(grid, 0)
    if (version >= QrLimits.FIRST_NAMED) drawVersion(grid, version)
    grid.fill(bytes.size * BYTE, skipped = TIMING, top = 0) { bytes[it / BYTE] shr BYTE - 1 - it % BYTE and 1 != 0 }
    val level = LEVELS.indexOf(redundancy)
    val best = QR_MASKS.indices.minBy { index ->
        masked(grid, index, level)
        qrPenalty(grid.dark, size).also { grid.turnOver(QR_MASKS[index]) }
    }
    masked(grid, best, level)
    return grid.modules()
}

/** The numbers that stand for them in the format. */
private val LEVELS = listOf(Redundancy.MEDIUM, Redundancy.LOW, Redundancy.HIGH, Redundancy.QUARTER)

/** The line of modules dark and light by turns. */
private const val TIMING = 6

private fun masked(grid: QrGrid, index: Int, level: Int) {
    grid.turnOver(QR_MASKS[index])
    drawFormat(grid, withCheckBits(level * QR_MASKS.size + index, FORMAT_GENERATOR, FORMAT_CHECK_BITS) xor QrLimits.FORMAT_MASK)
}

private fun drawAlignments(grid: QrGrid, version: Int) {
    if (version == 1) return
    val count = version / QrLimits.VERSIONS_PER_MARK + 2
    val step = if (version == 32) 26 else (version * 4 + count * 2 + 1) / (count * 2 - 2) * 2
    val places = List(count) { if (it == 0) TIMING else grid.size - 1 - TIMING - (count - 1 - it) * step }
    for (x in places) {
        for (y in places) {
            // Three corners have a finder.
            val isInCorner = (x == places.first() || x == places.last()) && (y == places.first() || y == places.last())
            if (!isInCorner || (x == places.last() && y == places.last())) grid.drawAlignment(x, y)
        }
    }
}

/** Two copies of [format] beside the finders, and the module that is always dark. */
private fun drawFormat(grid: QrGrid, format: Int) {
    fun bit(index: Int) = format shr index and 1 != 0
    val end = grid.size - 1
    for (i in 0 until BYTE) {
        grid.take(FORMAT_LINE, if (i < TIMING) i else i + 1, bit(i))
        grid.take(end - i, FORMAT_LINE, bit(i))
    }
    for (i in BYTE..LAST_FORMAT_BIT) {
        val left = LAST_FORMAT_BIT - i
        grid.take(if (left < TIMING) left else left + 1, FORMAT_LINE, bit(i))
        grid.take(FORMAT_LINE, end - left, bit(i))
    }
    grid.take(FORMAT_LINE, end - BYTE + 1, true)
}

private const val LAST_FORMAT_BIT = 14

private fun drawVersion(grid: QrGrid, version: Int) {
    val bits = withCheckBits(version, generator = 0x1f25, checkBits = 12)
    val start = grid.size - 11
    for (i in 0 until VERSION_BITS) {
        val isDark = bits shr i and 1 != 0
        val across = start + i % VERSION_ROWS
        grid.take(across, i / VERSION_ROWS, isDark)
        grid.take(i / VERSION_ROWS, across, isDark)
    }
}

private const val VERSION_BITS = 18
private const val VERSION_ROWS = 3

/** How hard a code is to read: for long runs, plain squares, parts like the finders and one colour more than the other. */
internal fun qrPenalty(dark: BooleanArray, size: Int): Int {
    var penalty = 0
    for (line in 0 until size) {
        penalty += linePenalty(size) { dark[line * size + it] }
        penalty += linePenalty(size) { dark[it * size + line] }
    }
    for (y in 0 until size - 1) {
        for (x in 0 until size - 1) {
            val i = y * size + x
            if (dark[i] == dark[i + 1] && dark[i] == dark[i + size] && dark[i] == dark[i + size + 1]) penalty += SQUARE_PENALTY
        }
    }
    val share = 100.0 * dark.count { it } / dark.size
    val stepsFromHalf = (abs(share - 50.0) / 5.0).toInt()
    return penalty + SHARE_PENALTY * stepsFromHalf
}

private const val SQUARE_PENALTY = 3
private const val SHARE_PENALTY = 10

private inline fun linePenalty(size: Int, isDark: (Int) -> Boolean): Int {
    val line = LineReader()
    for (i in 0 until size) line.read(isDark(i))
    return line.end()
}

private class LineReader {
    private var penalty = 0
    private var run = 0
    private var last = false

    /** The latest modules as bits, those before the line and after it as light. */
    private var latest = 0
    private var count = 0
    private var lastMatch = -FINDER_SKIP

    fun read(isDark: Boolean) {
        if (isDark == last) {
            run++
        } else {
            endRun()
            run = 1
            last = isDark
        }
        findFinder(isDark)
    }

    fun end(): Int {
        endRun()
        repeat(QUIET) { findFinder(isDark = false) }
        return penalty
    }

    private fun endRun() {
        if (run >= LONG_RUN) penalty += run - 2
    }

    /** Looks for the stripes of a finder that end [QUIET] modules ago, light on one side. */
    private fun findFinder(isDark: Boolean) {
        latest = latest shl 1 or (if (isDark) 1 else 0)
        val start = count++ - QUIET - FINDER_LENGTH + 1
        if (start < 0 || start - lastMatch < FINDER_SKIP || latest shr QUIET and FINDER_BITS != FINDER) return
        lastMatch = start
        if (latest shr QUIET + FINDER_LENGTH and QUIET_BITS == 0 || latest and QUIET_BITS == 0) penalty += FINDER_PENALTY
    }

    private companion object {
        const val LONG_RUN = 5
        const val QUIET = 4
        const val QUIET_BITS = 0xf
        const val FINDER = 0x5d
        const val FINDER_LENGTH = 7
        const val FINDER_BITS = 0x7f
        const val FINDER_SKIP = 4
        const val FINDER_PENALTY = 40
    }
}

private object QrLimits {
    const val END_BITS = 4
    const val FORMAT_MASK = 0x5412
    const val VERSIONS_PER_MARK = 7
    const val FIRST_NAMED = 7

    /** No text takes fewer bits a character than one of digits. */
    const val FEWEST_BITS = 3
    private val INDICATORS = intArrayOf(1, 2, 4)
    val HEADS = listOf(
        1..9 to QrHeads(INDICATORS, 4, intArrayOf(10, 9, 8)),
        10..26 to QrHeads(INDICATORS, 4, intArrayOf(12, 11, 16)),
        27..40 to QrHeads(INDICATORS, 4, intArrayOf(14, 13, 16)),
    )
}

/** How many bytes are for the text, by redundancy and version. */
private val DATA_SIZES: List<IntArray> = listOf(
    intArrayOf(
        19, 34, 55, 80, 108, 136, 156, 194, 232, 274, 324, 370, 428, 461, 523, 589, 647, 721, 795, 861, 932, 1006, 1094, 1174,
        1276, 1370, 1468, 1531, 1631, 1735, 1843, 1955, 2071, 2191, 2306, 2434, 2566, 2702, 2812, 2956,
    ),
    intArrayOf(
        16, 28, 44, 64, 86, 108, 124, 154, 182, 216, 254, 290, 334, 365, 415, 453, 507, 563, 627, 669, 714, 782, 860, 914, 1000,
        1062, 1128, 1193, 1267, 1373, 1455, 1541, 1631, 1725, 1812, 1914, 1992, 2102, 2216, 2334,
    ),
    intArrayOf(
        13, 22, 34, 48, 62, 76, 88, 110, 132, 154, 180, 206, 244, 261, 295, 325, 367, 397, 445, 485, 512, 568, 614, 664, 718,
        754, 808, 871, 911, 985, 1033, 1115, 1171, 1231, 1286, 1354, 1426, 1502, 1582, 1666,
    ),
    intArrayOf(
        9, 16, 26, 36, 46, 60, 66, 86, 100, 122, 140, 158, 180, 197, 223, 253, 283, 313, 341, 385, 406, 442, 464, 514, 538, 596,
        628, 661, 701, 745, 793, 845, 901, 961, 986, 1054, 1096, 1142, 1222, 1276,
    ),
)

/** How many blocks the bytes are in, by redundancy and version. */
private val BLOCKS: List<IntArray> = listOf(
    intArrayOf(
        1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20,
        21, 22, 24, 25,
    ),
    intArrayOf(
        1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37,
        38, 40, 43, 45, 47, 49,
    ),
    intArrayOf(
        1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48,
        51, 53, 56, 59, 62, 65, 68,
    ),
    intArrayOf(
        1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57,
        60, 63, 66, 70, 74, 77, 81,
    ),
)
