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
    val isUnseen = code in SOFT_HYPHEN..SOFT_HYPHEN || code in 0x200B..0x200F || code in 0x202A..0x202E || code in 0x2060..0x2064 ||
        code in 0xFE00..0xFE0F || code == 0xFEFF
    val splits = code == NON_JOINER

    private companion object {
        const val SOFT_HYPHEN = 0xAD
        const val NON_JOINER = 0x200C
    }
}

/** What a font says of its glyphs for the sake of the rules in its other tables. */
internal class GlyphDefinitions(private val table: FontTable) {
    private val attachments = table.u16(10)
    private val sets = if (table.i32(0) >= WITH_SETS) table.u16(12) else 0

    fun kindOf(glyph: Int, code: Int): ShapedGlyph.Kind = when {
        table.size == 0 -> if (code <= Char.MAX_VALUE.code &&
            code.toChar().category in MARKS
        ) {
            ShapedGlyph.Kind.MARK
        } else {
            ShapedGlyph.Kind.OTHER
        }
        else -> when (table.classOf(table.u16(4), glyph)) {
            1 -> ShapedGlyph.Kind.BASE
            2 -> ShapedGlyph.Kind.LIGATURE
            3 -> ShapedGlyph.Kind.MARK
            else -> ShapedGlyph.Kind.OTHER
        }
    }

    /** Whether a rule with these [marks] and this [set] of marks does not see [glyph]. */
    fun isPassedOver(glyph: ShapedGlyph, marks: Int, set: Int): Boolean = when (glyph.kind) {
        ShapedGlyph.Kind.BASE -> marks and 0x02 != 0
        ShapedGlyph.Kind.LIGATURE -> marks and 0x04 != 0
        ShapedGlyph.Kind.MARK -> marks and 0x08 != 0 || !isInSet(glyph.id, marks, set)
        ShapedGlyph.Kind.OTHER -> false
    }

    private fun isInSet(glyph: Int, marks: Int, set: Int): Boolean = when {
        marks and 0x10 != 0 -> sets != 0 && table.covered(sets + table.u32(sets + 4 + 4 * set), glyph) >= 0
        marks ushr 8 != 0 -> table.classOf(attachments, glyph) == marks ushr 8
        else -> true
    }

    private companion object {
        const val WITH_SETS = 0x10002
        val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK)
    }
}

/** The number of [glyph] in the list at [at]; -1 if it is not there. */
internal fun FontTable.covered(at: Int, glyph: Int): Int {
    val count = u16(at + 2)
    if (u16(at) == 1) return search(count) { u16(at + 4 + 2 * it) - glyph }
    val i = searchRange(at + 4, count, glyph)
    return if (i < 0) -1 else u16(at + 4 + 6 * i + 4) + glyph - u16(at + 4 + 6 * i)
}

/** The class that the table at [at] puts [glyph] into; 0 for those it does not name. */
internal fun FontTable.classOf(at: Int, glyph: Int): Int = when {
    at == 0 -> 0
    u16(at) == 1 -> (glyph - u16(at + 2)).let { if (it in 0 until u16(at + 4)) u16(at + 6 + 2 * it) else 0 }
    else -> searchRange(at + 4, u16(at + 2), glyph).let { if (it < 0) 0 else u16(at + 4 + 6 * it + 4) }
}

private fun FontTable.searchRange(at: Int, count: Int, glyph: Int) = search(count) {
    if (u16(at + 6 * it + 2) < glyph) {
        -1
    } else if (u16(at + 6 * it) > glyph) {
        1
    } else {
        0
    }
}
