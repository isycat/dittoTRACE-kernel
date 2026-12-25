package dittotrace.outlinefont

/** The rules that move the glyphs of a text to their places. */
internal class Positions(table: FontTable, definitions: GlyphDefinitions) : LayoutRules(table, definitions, extension = EXTENSION) {
    override fun apply(type: Int, at: Int, i: Int, depth: Int): Int {
        if (type == CONTEXT || type == CHAINED) return inContext(at, i, type == CHAINED, depth)
        val covered = table.covered(at + table.u16(at + 2), glyphs[i].id)
        if (covered < 0) return -1
        return when (type) {
            SINGLE -> {
                val values = table.u16(at + 4)
                val shared = at + 6
                move(glyphs[i], if (table.u16(at) == 1) shared else shared + 2 + covered * sizeOf(values), values)
                i + 1
            }
            PAIR -> pair(at, i, covered)
            ON_LETTER, ON_LIGATURE, ON_MARK -> attach(type, at, i, covered)
            else -> -1
        }
    }

    private fun sizeOf(values: Int) = 2 * values.countOneBits()

    private fun move(glyph: ShapedGlyph, record: Int, values: Int) {
        var at = record
        fun next(bit: Int) = if (values and bit != 0) table.i16(at).also { at += 2 } else 0
        glyph.offsetX += next(HAS_X)
        glyph.offsetY += next(HAS_Y)
        glyph.advance += next(HAS_ADVANCE)
    }

    private fun pair(at: Int, i: Int, covered: Int): Int {
        val other = next(i)
        if (other < 0) return -1
        val firstAt = at + 4
        val secondAt = at + 6
        val first = table.u16(firstAt)
        val second = table.u16(secondAt)
        val size = sizeOf(first) + sizeOf(second)
        val record = if (table.u16(at) == 1) recordOfGlyphs(at, covered, glyphs[other].id, size) else recordOfClasses(at, i, other, size)
        if (record == 0) return -1
        move(glyphs[i], record, first)
        move(glyphs[other], record + sizeOf(first), second)
        return if (second != 0) other + 1 else other
    }

    /** The record of a pair where each first glyph has a list of second ones; 0 where [other] is not on it. */
    private fun recordOfGlyphs(at: Int, covered: Int, other: Int, size: Int): Int {
        val sets = at + 10
        val set = at + table.u16(sets + 2 * covered)
        val k = search(table.u16(set)) { table.u16(set + 2 + it * (2 + size)) - other }
        return if (k < 0) 0 else set + 2 + k * (2 + size) + 2
    }

    /** The record of a pair where each class of first glyphs has one for each class of second ones. */
    private fun recordOfClasses(at: Int, i: Int, other: Int, size: Int): Int {
        val classes = at + 8
        val counts = at + 12
        val own = table.classOf(at + table.u16(classes), glyphs[i].id)
        val its = table.classOf(at + table.u16(classes + 2), glyphs[other].id)
        val count = table.u16(counts + 2)
        val records = counts + 4
        return if (its == 0 || own >= table.u16(counts) || its >= count) 0 else records + (own * count + its) * size
    }

    /** Puts a mark on a letter, on a part of a ligature, or on another mark. */
    private fun attach(type: Int, at: Int, i: Int, covered: Int): Int {
        val mark = glyphs[i]
        val under = carrier(type, i)
        if (under < 0) return -1
        val carrier = glyphs[under]
        val fields = at + 4
        val number = table.covered(at + table.u16(fields), carrier.id)
        val classes = table.u16(fields + 2)
        val marksAt = fields + 4
        val marks = at + table.u16(marksAt)
        val record = marks + 2 + 4 * covered
        val anchors = at + table.u16(marksAt + 2)
        val anchor = if (number < 0) {
            0
        } else if (type == ON_LIGATURE) {
            val parts = table.listed(anchors, number)
            anchor(parts, partUnder(mark, carrier, table.u16(parts)) * classes + table.u16(record))
        } else {
            anchor(anchors, number * classes + table.u16(record))
        }
        if (anchor == 0) return -1
        val own = marks + table.u16(record + 2)
        mark.offsetX = table.i16(anchor + 2) - table.i16(own + 2)
        mark.offsetY = height(anchor) - height(own)
        mark.carrier = carrier
        return i + 1
    }

    private fun height(anchor: Int): Int {
        val at = anchor + 4
        return table.i16(at)
    }

    /** Number [i] of the anchors of a list; 0 where the font has none there. */
    private fun anchor(list: Int, i: Int): Int = if (i < 0) 0 else table.listed(list, i).let { if (it == list) 0 else it }

    /** The number of the glyph that the mark at [i] can sit on, or -1. */
    private fun carrier(type: Int, i: Int): Int {
        if (type != ON_MARK) return (i - 1 downTo 0).firstOrNull { glyphs[it].kind != ShapedGlyph.Kind.MARK } ?: -1
        val before = previous(i)
        val fits = before >= 0 && glyphs[before].kind == ShapedGlyph.Kind.MARK && areTogether(glyphs[before], glyphs[i])
        return if (fits) before else -1
    }

    /** Which of the [count] parts of a ligature a mark sits on, from 0: the one that it came after, else the last. */
    private fun partUnder(mark: ShapedGlyph, carrier: ShapedGlyph, count: Int): Int {
        val isOfCarrier = mark.ligature != 0 && mark.ligature == carrier.ligature
        return (if (isOfCarrier && mark.part > 0) minOf(count, mark.part) else count) - 1
    }

    private fun areTogether(a: ShapedGlyph, b: ShapedGlyph) =
        if (a.ligature == b.ligature && (a.ligature == 0 || a.part == b.part)) true else isWhole(a) || isWhole(b)

    private fun isWhole(mark: ShapedGlyph) = mark.ligature != 0 && mark.part == 0

    private companion object {
        // What a record says of a glyph.
        const val HAS_X = 1
        const val HAS_Y = 2
        const val HAS_ADVANCE = 4

        // The kinds of rules.
        const val SINGLE = 1
        const val PAIR = 2
        const val ON_LETTER = 4
        const val ON_LIGATURE = 5
        const val ON_MARK = 6
        const val CONTEXT = 7
        const val CHAINED = 8
        const val EXTENSION = 9
    }
}
