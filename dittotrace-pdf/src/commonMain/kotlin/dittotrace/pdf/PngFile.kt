package dittotrace.pdf

import dittotrace.packing.Deflate
import dittotrace.packing.PackingError
import kotlin.math.abs

/** The points of a picture, line by line: three bytes of [colors] for each, and one of [opacity] where some let light through. */
internal class Pixels(val width: Int, val height: Int, val colors: ByteArray, val opacity: ByteArray?)

/** Reads PNG files of all kinds. */
internal object PngFile {
    private const val HEAD = 8
    private const val CHUNK_HEAD = 8
    private const val CHUNK_FRAME = 12
    private const val FIRST_CONTENT = HEAD + CHUNK_HEAD
    private const val DEPTH = FIRST_CONTENT + 8
    private const val KIND = DEPTH + 1
    private const val INTERLACE = DEPTH + 4
    private const val SMALLEST = FIRST_CONTENT + 13
    private const val PACKING_HEAD = 2

    /** Pictures of more points than this are not read. */
    private const val MOST_POINTS = 1L shl 28

    /** The first point, and the distance between points, of each pass over an interlaced picture: x, y, step in x, step in y. */
    private val PASSES = listOf("0088", "4088", "0448", "2044", "0224", "1022", "0112").map { pass -> pass.map { it.digitToInt() } }
    private val ONE_PASS = listOf(listOf(0, 0, 1, 1))

    fun isPng(file: ByteArray): Boolean =
        file.size > SMALLEST && file[0] == 0x89.toByte() && file.decodeToString(1, Int.SIZE_BYTES) == "PNG"

    /** The picture in [file], or null where the file is broken. */
    fun read(file: ByteArray): Pixels? = try {
        picture(file)
    } catch (_: PackingError) {
        null
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    private fun picture(file: ByteArray): Pixels? {
        val width = file.int(FIRST_CONTENT)
        val height = file.int(FIRST_CONTENT + Int.SIZE_BYTES)
        val style = PngStyle.of(file.byte(KIND), file.byte(DEPTH))
        if (style == null || minOf(width, height) <= 0 || width.toLong() * height > MOST_POINTS) return null
        val chunks = chunks(file)
        val packed = chunks.filter { it.first == "IDAT" }.map { it.second }
        val data = packed.fold(ByteArray(packed.sumOf { it.size }) to 0) { (all, at), part ->
            part.copyInto(all, at)
            all to at + part.size
        }.first
        if (data.size <= PACKING_HEAD) return null
        val passes = if (file.byte(INTERLACE) == 0) ONE_PASS else PASSES
        val sizes = passes.map { (x, y, stepX, stepY) -> count(width, x, stepX) to count(height, y, stepY) }
        val room = sizes.sumOf { (across, down) -> if (across == 0) 0 else down * (1 + style.lineSize(across)) }
        val lines = Deflate.unpack(data.copyOfRange(PACKING_HEAD, data.size), room)
        val palette = chunks.find { it.first == "PLTE" }?.second
        val painter = PngPainter(width, height, style, palette, chunks.find { it.first == "tRNS" }?.second)
        var at = 0
        for ((pass, size) in passes.zip(sizes)) if (size.first > 0) at = painter.paint(lines, at, pass, size)
        return painter.pixels()
    }

    private fun count(size: Int, first: Int, step: Int) = maxOf(0, (size - first + step - 1) / step)

    private fun chunks(file: ByteArray): List<Pair<String, ByteArray>> {
        val all = ArrayList<Pair<String, ByteArray>>()
        var at = HEAD
        while (at + CHUNK_FRAME <= file.size) {
            val size = file.int(at)
            if (size < 0 || size > file.size - at - CHUNK_FRAME) break
            val start = at + CHUNK_HEAD
            all += file.decodeToString(at + Int.SIZE_BYTES, start) to file.copyOfRange(start, start + size)
            at += size + CHUNK_FRAME
        }
        return all
    }

    private fun ByteArray.int(at: Int) = (0 until Int.SIZE_BYTES).fold(0) { value, i -> value shl Byte.SIZE_BITS or byte(at + i) }
}

private fun ByteArray.byte(at: Int) = this[at].toUByte().toInt()

/** What the bytes of a PNG picture mean: [channels] values for each point, of [depth] bits each. */
internal class PngStyle private constructor(val channels: Int, val depth: Int, val hasPalette: Boolean) {
    val hasOpacity: Boolean get() = channels == 2 || channels == 2 + 2
    val isGray: Boolean get() = channels <= 2 && !hasPalette

    /** The bytes of a line of [width] points. */
    fun lineSize(width: Int): Int = ((width.toLong() * channels * depth + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS).toInt()

    companion object {
        private const val PALETTE = 3

        /** How many values a point has in each kind of picture. */
        private val CHANNELS = mapOf(0 to 1, 2 to 3, PALETTE to 1, 4 to 2, 6 to 4)

        fun of(kind: Int, depth: Int): PngStyle? {
            val channels = CHANNELS[kind] ?: return null
            val isKnown = depth in listOf(1, 2, 4, 8, 16) && (depth >= Byte.SIZE_BITS || channels == 1)
            return if (isKnown) PngStyle(channels, depth, kind == PALETTE) else null
        }
    }
}

/** Puts the lines of a PNG picture into its points. */
private class PngPainter(
    private val width: Int,
    height: Int,
    private val style: PngStyle,
    private val palette: ByteArray?,
    private val clear: ByteArray?,
) {
    private val colors = ByteArray(width * height * COLORS)
    private val opacity = if (style.hasOpacity || clear != null) ByteArray(width * height) { -1 } else null
    private val reach = maxOf(1, style.channels * style.depth / Byte.SIZE_BITS)
    private val values = IntArray(style.channels)

    /** The value of each channel that is to be clear, where one colour is. */
    private val clearValues = if (clear == null || style.hasPalette) null else IntArray(clear.size / 2) { clear.short(2 * it) }

    fun pixels(): Pixels = Pixels(width, colors.size / COLORS / width, colors, opacity)

    /** Paints the lines from [start] on, which are one [pass] of this [size], and says where they end. */
    fun paint(lines: ByteArray, start: Int, pass: List<Int>, size: Pair<Int, Int>): Int {
        val (x, y, stepX, stepY) = pass
        val length = style.lineSize(size.first)
        var last = ByteArray(length)
        for (row in 0 until size.second) {
            val at = start + row * (length + 1)
            val line = lines.copyOfRange(at + 1, at + 1 + length)
            unfilter(lines.byte(at), line, last)
            for (column in 0 until size.first) paint((y + row * stepY) * width + x + column * stepX, line, column)
            last = line
        }
        return start + size.second * (length + 1)
    }

    /** Adds to each byte of [line] what was taken off it: something made of the bytes before it and above it. */
    private fun unfilter(kind: Int, line: ByteArray, above: ByteArray) {
        for (i in line.indices) {
            val a = if (i >= reach) line.byte(i - reach) else 0
            val b = above.byte(i)
            val c = if (i >= reach) above.byte(i - reach) else 0
            val guess = when (kind) {
                0 -> return
                1 -> a
                2 -> b
                AVERAGE -> (a + b) / 2
                else -> nearest(a, b, c)
            }
            line[i] = (line[i] + guess).toByte()
        }
    }

    private fun nearest(a: Int, b: Int, c: Int): Int {
        val toA = abs(b - c)
        val toB = abs(a - c)
        val toC = abs(a + b - 2 * c)
        return if (toA <= toB && toA <= toC) {
            a
        } else if (toB <= toC) {
            b
        } else {
            c
        }
    }

    private fun paint(point: Int, line: ByteArray, column: Int) {
        for (channel in values.indices) values[channel] = value(line, column * style.channels + channel)
        val index = values[0]
        when {
            style.hasPalette -> palette?.copyInto(colors, point * COLORS, index * COLORS, (index + 1) * COLORS)
            style.isGray -> colors.fill(shown(index), point * COLORS, (point + 1) * COLORS)
            else -> for (i in 0 until COLORS) colors[point * COLORS + i] = shown(values[i])
        }
        if (opacity == null) return
        opacity[point] = when {
            style.hasOpacity -> shown(values.last())
            style.hasPalette -> clear?.getOrNull(index) ?: -1
            else -> if (values.contentEquals(clearValues)) 0 else -1
        }
    }

    private fun value(line: ByteArray, index: Int): Int = when (style.depth) {
        Byte.SIZE_BITS -> line.byte(index)
        Short.SIZE_BITS -> line.short(2 * index)
        else -> {
            val bit = index * style.depth
            val shift = Byte.SIZE_BITS - style.depth - bit % Byte.SIZE_BITS
            line.byte(bit / Byte.SIZE_BITS) shr shift and (1 shl style.depth) - 1
        }
    }

    /** A value of the picture as one of 0 to 255. */
    private fun shown(value: Int): Byte =
        (if (style.depth > Byte.SIZE_BITS) value shr Byte.SIZE_BITS else value * FULL / ((1 shl style.depth) - 1)).toByte()

    private fun ByteArray.short(at: Int) = byte(at) shl Byte.SIZE_BITS or byte(at + 1)

    private companion object {
        const val COLORS = 3
        const val AVERAGE = 3
        const val FULL = 255
    }
}
