package dittotrace.outlinefont

/** The rules that put other glyphs in the place of those of a text. */
internal class Substitutions(table: FontTable, definitions: GlyphDefinitions) : LayoutRules(table, definitions, extension = EXTENSION) {
    private var ligatures = 0

    override fun isBackward(type: Int): Boolean = type == BACKWARD

    override fun apply(type: Int, at: Int, i: Int, depth: Int): Int {
        if (type == CONTEXT || type == CHAINED) return inContext(at, i, type == CHAINED, depth)
        val covered = table.covered(at + table.u16(at + 2), glyphs[i].id)
        if (covered < 0) return -1
        val place = at + 6 + 2 * covered
        return when (type) {
            SINGLE -> {
                val change = at + 4
                replace(i, if (table.u16(at) == 1) (glyphs[i].id + table.u16(change)) and LAST_GLYPH else table.u16(place))
                i + 1
            }
            SEVERAL -> several(at + table.u16(place), i)
            CHOICE -> choice(at + table.u16(place), i)
            LIGATURE -> ligature(at + table.u16(place), i)
            BACKWARD -> backward(at, i, covered)
            else -> -1
        }
    }

    /** Takes the first of the glyphs that a reader could choose from. */
    private fun choice(choices: Int, i: Int): Int {
        if (table.u16(choices) == 0) return -1
        replace(i, table.u16(choices + 2))
        return i + 1
    }

    private fun replace(i: Int, glyph: Int) {
        glyphs[i].id = glyph
        glyphs[i].kind = definitions.kindOf(glyph, glyphs[i].code)
    }

    private fun several(sequence: Int, i: Int): Int {
        val old = glyphs.removeAt(i)
        val count = table.u16(sequence)
        for (k in 0 until count) {
            val id = table.u16(sequence + 2 + 2 * k)
            val new = ShapedGlyph(id, old.code, definitions.kindOf(id, old.code))
            new.forms = old.forms
            glyphs.add(i + k, new)
        }
        return i + count
    }

    private fun ligature(set: Int, i: Int): Int {
        for (k in 0 until table.u16(set)) {
            val at = table.listed(set, k)
            val count = table.u16(at + 2)
            if (count == 0) continue
            val places = matched(i, count) { n, other -> other.id == table.u16(at + 2 + 2 * n) } ?: continue
            join(places, table.u16(at))
            return i + 1
        }
        return -1
    }

    /** Makes one [glyph] of those at [places]. The marks between them stay, and know which part they belong to. */
    private fun join(places: IntArray, glyph: Int) {
        val isOfMarks = places.all { glyphs[it].kind == ShapedGlyph.Kind.MARK }
        val number = if (isOfMarks) glyphs[places[0]].ligature else ++ligatures
        var parts = 0
        for ((k, place) in places.withIndex()) {
            val old = glyphs[place]
            var i = place + 1
            fun isBetween() = if (k < places.lastIndex) i < places[k + 1] else isOn(old, glyphs[i])
            while (!isOfMarks && i < glyphs.size && isBetween()) {
                val mark = glyphs[i++]
                mark.part = parts + if (isOn(old, mark) && mark.part > 0) mark.part else old.partCount
                mark.ligature = number
            }
            parts += old.partCount
        }
        val first = glyphs[places[0]]
        replace(places[0], glyph)
        if (!isOfMarks) {
            first.ligature = number
            first.partCount = parts
            first.part = 0
        }
        for (k in places.lastIndex downTo 1) glyphs.removeAt(places[k])
    }

    private fun isOn(letter: ShapedGlyph, mark: ShapedGlyph) =
        mark.kind == ShapedGlyph.Kind.MARK && letter.ligature != 0 && mark.ligature == letter.ligature

    private fun backward(at: Int, i: Int, covered: Int): Int {
        val before = at + 4
        val after = before + 2 + 2 * table.u16(before)
        val fits = { place: Int, other: ShapedGlyph -> table.covered(at + table.u16(place), other.id) >= 0 }
        if (!fitsBefore(i, before, fits) || !fitsAfter(i, after, fits)) return -1
        val replacements = after + 4 + 2 * table.u16(after)
        replace(i, table.u16(replacements + 2 * covered))
        return i + 1
    }

    private companion object {
        const val LAST_GLYPH = 0xffff

        // The kinds of rules.
        const val SINGLE = 1
        const val SEVERAL = 2
        const val CHOICE = 3
        const val LIGATURE = 4
        const val CONTEXT = 5
        const val CHAINED = 6
        const val EXTENSION = 7
        const val BACKWARD = 8
    }
}
