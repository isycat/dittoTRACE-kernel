package dittotrace.outlinefont

/** A glyph on its way through the tables of its font, which measure in units of the font. */
internal class ShapedGlyph(var id: Int, val code: Int, var kind: Kind) {
    enum class Kind { OTHER, BASE, LIGATURE, MARK }

    var advance = 0
    var offsetX = 0
    var offsetY = 0

    /** The glyph that this mark sits on. */
    var carrier: ShapedGlyph? = null

    /** Marks know the ligature that took in the letter before them, and which part of it that letter became. */
    var ligature = 0
    var part = 0
    var partCount = 1

    /** The features that are meant for this glyph alone, as the bits that the script gives them. */
    var forms = 0

    /** Whether the character only tells how others are shaped. */
    val isUnseen = code == SOFT_HYPHEN || code in 0x200B..0x200F || code in 0x202A..0x202E || code in 0x2060..0x2064 ||
        code in 0xFE00..0xFE0F || code == 0xFEFF
    val splits = code == NON_JOINER

    private companion object {
        const val SOFT_HYPHEN = 0xAD
        const val NON_JOINER = 0x200C
    }
}

/** What a font says of its glyphs for the sake of the rules in its other tables. */
internal class GlyphDefinitions(private val table: FontTable) {
    private val attachments = table.u16(ATTACHMENTS_AT)
    private val sets = if (table.i32(0) >= WITH_SETS) table.u16(SETS_AT) else 0

    fun kindOf(glyph: Int, code: Int): ShapedGlyph.Kind = when {
        table.size == 0 -> if (code <= Char.MAX_VALUE.code && code.toChar().category in MARKS) {
            ShapedGlyph.Kind.MARK
        } else {
            ShapedGlyph.Kind.OTHER
        }
        else -> when (table.classOf(table.u16(CLASSES_AT), glyph)) {
            BASE -> ShapedGlyph.Kind.BASE
            LIGATURE -> ShapedGlyph.Kind.LIGATURE
            MARK -> ShapedGlyph.Kind.MARK
            else -> ShapedGlyph.Kind.OTHER
        }
    }

    /** Whether a rule with these [marks] and this [set] of marks does not see [glyph]. */
    fun isPassedOver(glyph: ShapedGlyph, marks: Int, set: Int): Boolean = when (glyph.kind) {
        ShapedGlyph.Kind.BASE -> marks and SKIPS_BASES != 0
        ShapedGlyph.Kind.LIGATURE -> marks and SKIPS_LIGATURES != 0
        ShapedGlyph.Kind.MARK -> marks and SKIPS_MARKS != 0 || !isInSet(glyph.id, marks, set)
        ShapedGlyph.Kind.OTHER -> false
    }

    private fun isInSet(glyph: Int, marks: Int, set: Int): Boolean = when {
        marks and SEES_SET != 0 -> sets != 0 && table.covered(placeOfSet(set), glyph) >= 0
        marks ushr CLASS_SHIFT != 0 -> table.classOf(attachments, glyph) == marks ushr CLASS_SHIFT
        else -> true
    }

    private fun placeOfSet(set: Int): Int {
        val places = sets + 4
        return sets + table.u32(places + Int.SIZE_BYTES * set)
    }

    companion object {
        /** The bit of a rule's marks that says that it sees only the marks of one set. */
        const val SEES_SET = 0x10

        private const val SKIPS_BASES = 0x02
        private const val SKIPS_LIGATURES = 0x04
        private const val SKIPS_MARKS = 0x08
        private const val CLASS_SHIFT = 8

        private const val BASE = 1
        private const val LIGATURE = 2
        private const val MARK = 3

        private const val CLASSES_AT = 4
        private const val ATTACHMENTS_AT = 10
        private const val SETS_AT = 12
        private const val WITH_SETS = 0x10002
        private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK)
    }
}

private const val RANGE_SIZE = 6

/** The number of [glyph] in the list at [at]; -1 if it is not there. */
internal fun FontTable.covered(at: Int, glyph: Int): Int {
    val count = u16(at + 2)
    val list = at + 4
    if (u16(at) == 1) return search(count) { u16(list + 2 * it) - glyph }
    val i = searchRange(list, count, glyph)
    return if (i < 0) -1 else valueOfRange(list, i) + glyph - u16(list + RANGE_SIZE * i)
}

/** The class that the table at [at] puts [glyph] into; 0 for those it does not name. */
internal fun FontTable.classOf(at: Int, glyph: Int): Int {
    if (at == 0) return 0
    val list = at + 4
    if (u16(at) == 1) {
        val index = glyph - u16(at + 2)
        return if (index in 0 until u16(list)) u16(list + 2 + 2 * index) else 0
    }
    val i = searchRange(list, u16(at + 2), glyph)
    return if (i < 0) 0 else valueOfRange(list, i)
}

/** What a range says after its first and last glyph. */
private fun FontTable.valueOfRange(list: Int, i: Int): Int {
    val at = list + RANGE_SIZE * i + 4
    return u16(at)
}

private fun FontTable.searchRange(at: Int, count: Int, glyph: Int) = search(count) {
    if (u16(at + RANGE_SIZE * it + 2) < glyph) {
        -1
    } else if (u16(at + RANGE_SIZE * it) > glyph) {
        1
    } else {
        0
    }
}
