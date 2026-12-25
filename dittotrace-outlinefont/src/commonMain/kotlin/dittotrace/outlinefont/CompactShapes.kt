package dittotrace.outlinefont

private const val ESCAPE = 12
private const val LAST_KEY = 21
private const val LONG_NUMBER = 29
private const val FRACTION = 30
private const val HALF_BYTE = 0xf

// The keys of a font's dictionaries. Those of two bytes start with an escape.
private const val GLYPHS = 17
private const val PRIVATE = 18
private const val LOCAL = 19
private const val PARTS = 0xc24
private const val PART_OF = 0xc25

private const val RANGES = 3
private const val RANGE_SIZE = 3

/** Outlines of cubic curves, as the Compact Font Format of OpenType has them. */
internal class CompactShapes private constructor(
    private val table: FontTable,
    private val glyphs: CompactIndex,
    private val shared: CompactIndex,
    private val parts: List<CompactIndex>,
    private val partOf: (Int) -> Int,
) : GlyphShapes {
    override fun draw(glyph: Int, pen: GlyphPen): Boolean {
        if (glyph !in 0 until glyphs.count) return false
        val local = parts.getOrNull(partOf(glyph)) ?: CompactIndex(table, table.size)
        return CompactProgram(pen, local, shared).run(glyphs[glyph]) != Ended.WRONG
    }

    companion object {
        fun of(table: FontTable): CompactShapes? {
            val names = CompactIndex(table, table.u8(2))
            val tops = CompactIndex(table, names.end)
            val texts = CompactIndex(table, tops.end)
            val shared = CompactIndex(table, texts.end)
            val top = values(tops[0])
            val glyphs = top[GLYPHS]?.firstOrNull() ?: return null
            val parts = top[PARTS]?.firstOrNull()?.let { CompactIndex(table, it) }
            val locals = if (parts == null) listOf(local(table, top)) else (0 until parts.count).map { local(table, values(parts[it])) }
            val partOf = top[PART_OF]?.firstOrNull()
            return CompactShapes(table, CompactIndex(table, glyphs), shared, locals) { if (partOf == null) 0 else part(table, partOf, it) }
        }

        private fun local(table: FontTable, values: Map<Int, List<Int>>): CompactIndex {
            val place = values[PRIVATE]?.takeIf { it.size == 2 } ?: return CompactIndex(table, table.size)
            val own = values(table.part(place[1], place[0]))[LOCAL]?.firstOrNull() ?: return CompactIndex(table, table.size)
            return CompactIndex(table, place[1] + own)
        }

        /** The part that [glyph] is in: from a list of all glyphs, or from one of ranges, each with its first glyph. */
        private fun part(table: FontTable, at: Int, glyph: Int): Int {
            if (table.u8(at) == 0) return table.u8(at + 1 + glyph)
            fun first(i: Int) = table.u16(at + RANGES + RANGE_SIZE * i)
            val i = search(table.u16(at + 1)) {
                if (first(it + 1) <= glyph) {
                    -1
                } else if (first(it) > glyph) {
                    1
                } else {
                    0
                }
            }
            return table.u8(at + RANGES + 2 + RANGE_SIZE * i)
        }

        /** The whole numbers that a dictionary has under its keys. Fractions are not needed and read as 0. */
        private fun values(table: FontTable): Map<Int, List<Int>> {
            val values = HashMap<Int, List<Int>>()
            var numbers = ArrayList<Int>()
            var at = 0
            while (at < table.size) {
                val first = table.u8(at++)
                when {
                    first == ESCAPE -> values[table.u16(at++ - 1)] = numbers.also { numbers = ArrayList() }
                    first <= LAST_KEY -> values[first] = numbers.also { numbers = ArrayList() }
                    first == LONG_NUMBER -> numbers += table.i32(at).also { at += Int.SIZE_BYTES }
                    first == FRACTION -> {
                        at = pastFraction(table, at)
                        numbers += 0
                    }
                    else -> numbers += wholeNumber(table, first, at).also { at += lengthAfter(first) }
                }
            }
            return values
        }

        private fun pastFraction(table: FontTable, from: Int): Int {
            var at = from
            while (at < table.size && table.u8(at) and HALF_BYTE != HALF_BYTE) at++
            return at + 1
        }
    }
}
