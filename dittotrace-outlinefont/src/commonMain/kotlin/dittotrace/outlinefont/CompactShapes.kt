package dittotrace.outlinefont

/** Outlines of cubic curves, as the Compact Font Format of OpenType has them. */
internal class CompactShapes private constructor(
    private val table: FontTable,
    private val glyphs: Index,
    private val shared: Index,
    private val parts: List<Index>,
    private val partOf: (Int) -> Int,
) : GlyphShapes {
    /** A list of pieces of the [table], the first of which is number 0. */
    private class Index(private val table: FontTable, private val at: Int) {
        val count = table.u16(at)
        private val size = table.u8(at + 2)
        private val base = at + 2 + size * (count + 1)

        val end: Int get() = if (count == 0) at + 2 else base + offset(count)

        private fun offset(i: Int): Int = (0 until size).fold(0) { sum, k -> (sum shl 8) or table.u8(at + 3 + i * size + k) }

        fun start(i: Int): Int = base + offset(i)

        operator fun get(i: Int): FontTable = if (i in 0 until count) table.part(start(i), start(i + 1) - start(i)) else FontTable.EMPTY
    }

    override fun draw(glyph: Int, pen: GlyphPen): Boolean {
        if (glyph !in 0 until glyphs.count) return false
        val local = parts.getOrNull(partOf(glyph)) ?: Index(table, table.size)
        return Program(pen, local).run(glyphs[glyph], 0) != Ended.WRONG
    }

    private enum class Ended { NOT_YET, YES, WRONG }

    /** Runs the small programs that draw the glyphs. */
    private inner class Program(private val pen: GlyphPen, private val local: Index) {
        private val stack = DoubleArray(STACK)
        private var size = 0
        private var x = 0.0
        private var y = 0.0
        private var hints = 0
        private var hasWidth = false
        private var steps = 0

        fun run(code: FontTable, depth: Int): Ended {
            if (depth > DEEPEST) return Ended.WRONG
            var at = 0
            while (at < code.size) {
                if (++steps > MOST_STEPS) return Ended.WRONG
                val first = code.u8(at++)
                if (first >= 32 || first == 28) {
                    if (size == STACK) return Ended.WRONG
                    at += push(code, first, at)
                    continue
                }
                when (first) {
                    1, 3, 18, 23 -> addHints()
                    19, 20 -> {
                        addHints()
                        at += (hints + 7) / 8
                    }
                    10, 29 -> {
                        if (size == 0) return Ended.WRONG
                        val index = if (first == 10) local else shared
                        val ended = run(index[stack[--size].toInt() + bias(index)], depth + 1)
                        if (ended != Ended.NOT_YET) return ended
                    }
                    11 -> return Ended.NOT_YET
                    14 -> return Ended.YES
                    12 -> if (!flex(code.u8(at++))) return Ended.WRONG
                    else -> if (!line(first)) return Ended.WRONG
                }
            }
            return Ended.YES
        }

        private fun bias(index: Index) = if (index.count < 1240) {
            107
        } else if (index.count < 33900) {
            1131
        } else {
            32768
        }

        /** Reads the number that starts with the byte [first], and returns how many bytes more it takes. */
        private fun push(code: FontTable, first: Int, at: Int): Int {
            val (value, length) = when {
                first == 28 -> code.i16(at).toDouble() to 2
                first <= 246 -> (first - 139).toDouble() to 0
                first <= 250 -> ((first - 247) * 256 + code.u8(at) + 108).toDouble() to 1
                first <= 254 -> (-(first - 251) * 256 - code.u8(at) - 108).toDouble() to 1
                else -> code.i32(at) / FIXED_ONE to 4
            }
            stack[size++] = value
            return length
        }

        private fun addHints() {
            hints += size / 2
            hasWidth = true
            size = 0
        }

        private fun move(byX: Double, byY: Double) {
            x += byX
            y += byY
            pen.moveTo(x, y)
        }

        private fun lineBy(byX: Double, byY: Double) {
            x += byX
            y += byY
            pen.lineTo(x, y)
        }

        private fun curveBy(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double) {
            val firstX = x + ax
            val firstY = y + ay
            val secondX = firstX + bx
            val secondY = firstY + by
            x = secondX + cx
            y = secondY + cy
            pen.curveTo(firstX, firstY, secondX, secondY, x, y)
        }

        /** The first number of a glyph's first command may be its width, which is known from elsewhere. */
        private fun skipWidth(expected: Int): Int {
            val skipped = if (!hasWidth && size > expected) size - expected else 0
            hasWidth = true
            return skipped
        }

        private fun line(command: Int): Boolean {
            val s = stack
            var i = 0
            when (command) {
                21 -> skipWidth(2).let { move(s[it], s[it + 1]) }
                22 -> move(s[skipWidth(1)], 0.0)
                4 -> move(0.0, s[skipWidth(1)])
                5 -> while (i + 2 <= size) lineBy(s[i++], s[i++])
                6, 7 -> while (i < size) if ((command == 6) == (i % 2 == 0)) lineBy(s[i++], 0.0) else lineBy(0.0, s[i++])
                8, 24 -> {
                    while (i + 6 <= size) curveBy(s[i++], s[i++], s[i++], s[i++], s[i++], s[i++])
                    if (command == 24 && i + 2 <= size) lineBy(s[i++], s[i])
                }
                25 -> {
                    while (i + 8 <= size) lineBy(s[i++], s[i++])
                    if (i + 6 <= size) curveBy(s[i++], s[i++], s[i++], s[i++], s[i++], s[i])
                }
                26 -> {
                    var side = if (size % 4 != 0) s[i++] else 0.0
                    while (i + 4 <= size) {
                        curveBy(side, s[i++], s[i++], s[i++], 0.0, s[i++])
                        side = 0.0
                    }
                }
                27 -> {
                    var side = if (size % 4 != 0) s[i++] else 0.0
                    while (i + 4 <= size) {
                        curveBy(s[i++], side, s[i++], s[i++], s[i++], 0.0)
                        side = 0.0
                    }
                }
                30, 31 -> {
                    var isLevel = command == 31
                    while (i + 4 <= size) {
                        val last = if (size - i == 5) s[i + 4] else 0.0
                        if (isLevel) {
                            curveBy(s[i], 0.0, s[i + 1], s[i + 2], last, s[i + 3])
                        } else {
                            curveBy(0.0, s[i], s[i + 1], s[i + 2], s[i + 3], last)
                        }
                        isLevel = !isLevel
                        i += 4
                    }
                }
                else -> return false
            }
            size = 0
            return true
        }

        /** Two curves that are nearly a line. */
        private fun flex(command: Int): Boolean {
            val s = stack
            when (command) {
                34 -> {
                    curveBy(s[0], 0.0, s[1], s[2], s[3], 0.0)
                    curveBy(s[4], 0.0, s[5], -s[2], s[6], 0.0)
                }
                35 -> {
                    curveBy(s[0], s[1], s[2], s[3], s[4], s[5])
                    curveBy(s[6], s[7], s[8], s[9], s[10], s[11])
                }
                36 -> {
                    curveBy(s[0], s[1], s[2], s[3], s[4], 0.0)
                    curveBy(s[5], 0.0, s[6], s[7], s[8], -(s[1] + s[3] + s[7]))
                }
                37 -> {
                    val byX = s[0] + s[2] + s[4] + s[6] + s[8]
                    val byY = s[1] + s[3] + s[5] + s[7] + s[9]
                    curveBy(s[0], s[1], s[2], s[3], s[4], s[5])
                    if (byX * byX >
                        byY * byY
                    ) {
                        curveBy(s[6], s[7], s[8], s[9], s[10], -byY)
                    } else {
                        curveBy(s[6], s[7], s[8], s[9], -byX, s[10])
                    }
                }
                else -> return false
            }
            size = 0
            return true
        }
    }

    companion object {
        private const val STACK = 513
        private const val DEEPEST = 10
        private const val MOST_STEPS = 1_000_000
        private const val FIXED_ONE = 65536.0
        private const val ESCAPE = 12
        private const val GLYPHS = 17
        private const val PRIVATE = 18
        private const val LOCAL = 19
        private const val PARTS = (ESCAPE shl 8) + 36
        private const val PART_OF = (ESCAPE shl 8) + 37

        fun of(table: FontTable): CompactShapes? {
            val names = Index(table, table.u8(2))
            val tops = Index(table, names.end)
            val texts = Index(table, tops.end)
            val shared = Index(table, texts.end)
            val top = values(tops[0])
            val glyphs = top[GLYPHS]?.firstOrNull() ?: return null
            val parts = top[PARTS]?.firstOrNull()?.let { Index(table, it) }
            val locals = if (parts == null) listOf(local(table, top)) else (0 until parts.count).map { local(table, values(parts[it])) }
            val partOf = top[PART_OF]?.firstOrNull()
            return CompactShapes(table, Index(table, glyphs), shared, locals) { if (partOf == null) 0 else part(table, partOf, it) }
        }

        private fun local(table: FontTable, values: Map<Int, List<Int>>): Index {
            val place = values[PRIVATE]?.takeIf { it.size == 2 } ?: return Index(table, table.size)
            val own = values(table.part(place[1], place[0]))[LOCAL]?.firstOrNull() ?: return Index(table, table.size)
            return Index(table, place[1] + own)
        }

        private fun part(table: FontTable, at: Int, glyph: Int): Int {
            if (table.u8(at) == 0) return table.u8(at + 1 + glyph)
            fun first(i: Int) = table.u16(at + 3 + 3 * i)
            val i = search(table.u16(at + 1)) {
                if (first(it + 1) <= glyph) {
                    -1
                } else if (first(it) > glyph) {
                    1
                } else {
                    0
                }
            }
            return table.u8(at + 5 + 3 * i)
        }

        /** The whole numbers that a dictionary has under its keys. Fractions are not needed and read as 0. */
        private fun values(table: FontTable): Map<Int, List<Int>> {
            val values = HashMap<Int, List<Int>>()
            var numbers = ArrayList<Int>()
            var at = 0
            while (at < table.size) {
                val first = table.u8(at++)
                when {
                    first <= 21 -> {
                        values[if (first == ESCAPE) (ESCAPE shl 8) + table.u8(at++) else first] = numbers
                        numbers = ArrayList()
                    }
                    first == 28 -> numbers += table.i16(at).also { at += 2 }
                    first == 29 -> numbers += table.i32(at).also { at += 4 }
                    first == 30 -> {
                        while (at < table.size && table.u8(at) and 0xf != 0xf) at++
                        at++
                        numbers += 0
                    }
                    first <= 246 -> numbers += first - 139
                    first <= 250 -> numbers += (first - 247) * 256 + table.u8(at++) + 108
                    else -> numbers += -(first - 251) * 256 - table.u8(at++) - 108
                }
            }
            return values
        }
    }
}
