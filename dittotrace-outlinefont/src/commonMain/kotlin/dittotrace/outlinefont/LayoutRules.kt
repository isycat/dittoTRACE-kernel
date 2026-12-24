package dittotrace.outlinefont

/** A feature of a font that a text asks for; one with a [form] acts only on the glyphs that have that bit. */
internal data class Feature(val tag: String, val form: Int = 0)

/** The rules of an OpenType table that change the glyphs of a text, or their places. */
internal abstract class LayoutRules(
    protected val table: FontTable,
    protected val definitions: GlyphDefinitions,
    private val extension: Int,
) {
    protected var glyphs: MutableList<ShapedGlyph> = ArrayList()
        private set
    protected var marks = 0
        private set
    private var set = 0
    private var steps = 0
    private val lookups = table.u16(8)
    private val features = table.u16(6)

    /** Applies the rule of the kind [type] at [at] to the glyph with the number [i]; returns the number to go on from, or -1. */
    protected abstract fun apply(type: Int, at: Int, i: Int, depth: Int): Int

    protected open fun isBackward(type: Int): Boolean = false

    /** The place of what the font says of the first of the [scripts] that it knows; 0 if it knows none. */
    private fun system(scripts: List<String>): Int {
        val list = table.u16(4)
        if (list == 0) return 0
        val known = (0 until table.u16(list)).associate { table.tag(list + 2 + 6 * it) to list + table.u16(list + 6 + 6 * it) }
        val script = scripts.firstNotNullOfOrNull { known[it] } ?: return 0
        return if (table.u16(script) == 0) 0 else script + table.u16(script)
    }

    private fun tag(feature: Int) = table.tag(features + 2 + 6 * feature)

    private fun featuresOf(system: Int) = (0 until table.u16(system + 4)).map { table.u16(system + 6 + 2 * it) }

    fun has(tag: String, scripts: List<String>): Boolean = system(scripts).let { at -> at != 0 && featuresOf(at).any { tag(it) == tag } }

    /** Gives [run] what the [wanted] features do, in the order that the font has its rules in. */
    fun apply(run: MutableList<ShapedGlyph>, scripts: List<String>, wanted: List<Feature>) {
        val system = system(scripts)
        if (system == 0) return
        glyphs = run
        steps = 0
        val forms = HashMap<Int, Int>()
        fun use(feature: Int, form: Int) {
            val at = features + table.u16(features + 6 + 6 * feature)
            for (i in 0 until table.u16(at + 2)) {
                val lookup = table.u16(at + 4 + 2 * i)
                forms[lookup] = if (form == 0) ALWAYS else (forms[lookup] ?: 0) or form
            }
        }
        val required = table.u16(system + 2)
        if (required != NOTHING) use(required, 0)
        val byTag = featuresOf(system).asReversed().associateBy { tag(it) }
        for ((tag, form) in wanted) byTag[tag]?.let { use(it, form) }
        for ((lookup, form) in forms.entries.sortedBy { it.key }) apply(lookup, form)
    }

    private fun apply(lookup: Int, form: Int) {
        fun isMeant(i: Int) = form == ALWAYS || glyphs[i].forms and form != 0
        if (isBackward(typeOf(lookup))) {
            for (i in glyphs.indices.reversed()) if (isMeant(i)) apply(lookup, i, 0)
            return
        }
        var i = 0
        while (i < glyphs.size) {
            val next = if (isMeant(i)) apply(lookup, i, 0) else -1
            i = if (next < 0) i + 1 else next
        }
    }

    private fun place(lookup: Int) = lookups + table.u16(lookups + 2 + 2 * lookup)

    private fun typeOf(lookup: Int): Int {
        val at = place(lookup)
        val type = table.u16(at)
        return if (type == extension) table.u16(at + table.u16(at + 6) + 2) else type
    }

    protected fun apply(lookup: Int, i: Int, depth: Int): Int {
        if (depth > DEEPEST || lookup >= table.u16(lookups) || i >= glyphs.size) return -1
        val at = place(lookup)
        val type = table.u16(at)
        val count = table.u16(at + 4)
        val before = marks
        val setBefore = set
        marks = table.u16(at + 2)
        set = if (marks and 0x10 != 0) table.u16(at + 6 + 2 * count) else 0
        var next = -1
        if (!isPassedOver(glyphs[i])) {
            var k = 0
            while (next < 0 && k < count && ++steps < MOST_STEPS) {
                val rule = at + table.u16(at + 6 + 2 * k++)
                next =
                    if (type == extension) {
                        apply(
                            table.u16(rule + 2),
                            rule + table.u32(rule + 4),
                            i,
                            depth,
                        )
                    } else {
                        apply(type, rule, i, depth)
                    }
            }
        }
        marks = before
        set = setBefore
        return next
    }

    private fun isPassedOver(glyph: ShapedGlyph) = glyph.isUnseen || definitions.isPassedOver(glyph, marks, set)

    /** The next glyph that the rule sees after number [i], or before it; -1 where there is none. */
    protected fun next(i: Int): Int = following(i, 1)

    protected fun previous(i: Int): Int = following(i, -1)

    private fun following(i: Int, step: Int): Int {
        var k = i + step
        while (k in glyphs.indices && isPassedOver(glyphs[k])) {
            if (glyphs[k].splits) return -1
            k += step
        }
        return if (k in glyphs.indices) k else -1
    }

    /** The numbers of the glyphs from [i] on that [fits] the second to the last of [count] things; null if some do not. */
    protected inline fun matched(i: Int, count: Int, fits: (Int, ShapedGlyph) -> Boolean): IntArray? {
        val places = IntArray(count)
        places[0] = i
        for (k in 1 until count) {
            val next = next(places[k - 1])
            if (next < 0 || !fits(k, glyphs[next])) return null
            places[k] = next
        }
        return places
    }

    /** Rules that act where glyphs stand among certain others. A chained one looks at those around them too. */
    protected fun inContext(at: Int, i: Int, isChained: Boolean, depth: Int): Int {
        val glyph = glyphs[i].id
        when (table.u16(at)) {
            1 -> {
                val covered = table.covered(at + table.u16(at + 2), glyph)
                if (covered < 0) return -1
                return anyOf(at + table.u16(at + 6 + 2 * covered), i, isChained, depth) { _, value, other -> value == other.id }
            }
            2 -> {
                if (table.covered(at + table.u16(at + 2), glyph) < 0) return -1
                val classes = if (isChained) IntArray(3) { at + table.u16(at + 4 + 2 * it) } else IntArray(3) { at + table.u16(at + 4) }
                val sets = if (isChained) at + 10 else at + 6
                val own = table.classOf(classes[INPUT], glyph)
                if (own >= table.u16(sets) || table.u16(sets + 2 + 2 * own) == 0) return -1
                val set = at + table.u16(sets + 2 + 2 * own)
                return anyOf(set, i, isChained, depth) { side, value, other -> table.classOf(classes[side], other.id) == value }
            }
            3 -> return inCoverage(at, i, isChained, depth)
            else -> return -1
        }
    }

    private fun inCoverage(at: Int, i: Int, isChained: Boolean, depth: Int): Int {
        val fits = { _: Int, value: Int, other: ShapedGlyph -> table.covered(at + value, other.id) >= 0 }
        if (isChained) return chained(at + 2, i, hasFirst = true, depth, fits)
        val count = table.u16(at + 2)
        val actions = table.u16(at + 4)
        if (count == 0 || !fits(INPUT, table.u16(at + 6), glyphs[i])) return -1
        val places = matched(i, count) { k, other -> fits(INPUT, table.u16(at + 6 + 2 * k), other) } ?: return -1
        return act(places, at + 6 + 2 * count, actions, depth)
    }

    private fun anyOf(set: Int, i: Int, isChained: Boolean, depth: Int, fits: (Int, Int, ShapedGlyph) -> Boolean): Int {
        for (k in 0 until table.u16(set)) {
            val rule = set + table.u16(set + 2 + 2 * k)
            val next = if (isChained) chained(rule, i, hasFirst = false, depth, fits) else plain(rule, i, depth, fits)
            if (next >= 0) return next
        }
        return -1
    }

    private fun plain(rule: Int, i: Int, depth: Int, fits: (Int, Int, ShapedGlyph) -> Boolean): Int {
        val count = table.u16(rule)
        if (count == 0) return -1
        val places = matched(i, count) { k, other -> fits(INPUT, table.u16(rule + 2 + 2 * k), other) } ?: return -1
        return act(places, rule + 2 + 2 * count, table.u16(rule + 2), depth)
    }

    /** [hasFirst] says that the rule names the first glyph too. */
    private fun chained(rule: Int, i: Int, hasFirst: Boolean, depth: Int, fits: (Int, Int, ShapedGlyph) -> Boolean): Int {
        val before = table.u16(rule)
        val input = rule + 2 + 2 * before
        val count = table.u16(input)
        val named = input + if (hasFirst) 2 else 0
        if (count == 0 || (hasFirst && !fits(INPUT, table.u16(named), glyphs[i]))) return -1
        val places = matched(i, count) { k, other -> fits(INPUT, table.u16(named + 2 * k), other) } ?: return -1
        var at = i
        for (k in 0 until before) {
            at = previous(at)
            if (at < 0 || !fits(BEFORE, table.u16(rule + 2 + 2 * k), glyphs[at])) return -1
        }
        val after = named + 2 * count
        at = places.last()
        for (k in 0 until table.u16(after)) {
            at = next(at)
            if (at < 0 || !fits(AFTER, table.u16(after + 2 + 2 * k), glyphs[at])) return -1
        }
        val actions = after + 2 + 2 * table.u16(after)
        return act(places, actions + 2, table.u16(actions), depth)
    }

    /** Does what a rule says for the glyphs at [places], which move as glyphs come and go. */
    private fun act(places: IntArray, actions: Int, count: Int, depth: Int): Int {
        val now = places.toMutableList()
        var end = places.last() + 1
        for (k in 0 until count) {
            val which = table.u16(actions + 4 * k)
            if (which >= now.size) continue
            val before = glyphs.size
            apply(table.u16(actions + 4 * k + 2), now[which], depth + 1)
            val change = glyphs.size - before
            if (change == 0) continue
            end = maxOf(end + change, now[which])
            if (change > 0) repeat(change) { now.add(which + 1 + it, now[which] + 1 + it) }
            val gone = minOf(-change, now.size - which - 1)
            if (change < 0) repeat(gone) { now.removeAt(which + 1) }
            for (i in which + 1 + maxOf(change, 0) until now.size) now[i] += change
        }
        return maxOf(end, 0)
    }

    private companion object {
        const val ALWAYS = -1
        const val NOTHING = 0xffff
        const val DEEPEST = 6
        const val MOST_STEPS = 1_000_000
        const val BEFORE = 0
        const val INPUT = 1
        const val AFTER = 2
    }
}

/** The rules that put other glyphs in the place of those of a text. */
internal class Substitutions(table: FontTable, definitions: GlyphDefinitions) : LayoutRules(table, definitions, extension = 7) {
    private var ligatures = 0

    override fun isBackward(type: Int): Boolean = type == 8

    override fun apply(type: Int, at: Int, i: Int, depth: Int): Int {
        if (type == 5 || type == 6) return inContext(at, i, type == 6, depth)
        val covered = table.covered(at + table.u16(at + 2), glyphs[i].id)
        if (covered < 0) return -1
        return when (type) {
            1 -> {
                val single = if (table.u16(at) == 1) (glyphs[i].id + table.u16(at + 4)) and 0xffff else table.u16(at + 6 + 2 * covered)
                replace(i, single)
                i + 1
            }
            2 -> several(at + table.u16(at + 6 + 2 * covered), i)
            3 -> {
                val choices = at + table.u16(at + 6 + 2 * covered)
                if (table.u16(choices) == 0) return -1
                replace(i, table.u16(choices + 2))
                i + 1
            }
            4 -> ligature(at + table.u16(at + 6 + 2 * covered), i)
            8 -> backward(at, i, covered)
            else -> -1
        }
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
            val at = set + table.u16(set + 2 + 2 * k)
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
            while (!isOfMarks && i < glyphs.size &&
                (if (k < places.lastIndex) i < places[k + 1] else isOn(old, glyphs[i]))
            ) {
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
        var place = i
        val before = table.u16(at + 4)
        for (k in 0 until before) {
            place = previous(place)
            if (place < 0 || table.covered(at + table.u16(at + 6 + 2 * k), glyphs[place].id) < 0) return -1
        }
        val after = at + 6 + 2 * before
        place = i
        for (k in 0 until table.u16(after)) {
            place = next(place)
            if (place < 0 || table.covered(at + table.u16(after + 2 + 2 * k), glyphs[place].id) < 0) return -1
        }
        replace(i, table.u16(after + 4 + 2 * table.u16(after) + 2 * covered))
        return i + 1
    }
}

/** The rules that move the glyphs of a text to their places. */
internal class Positions(table: FontTable, definitions: GlyphDefinitions) : LayoutRules(table, definitions, extension = 9) {
    override fun apply(type: Int, at: Int, i: Int, depth: Int): Int {
        if (type == 7 || type == 8) return inContext(at, i, type == 8, depth)
        val covered = table.covered(at + table.u16(at + 2), glyphs[i].id)
        if (covered < 0) return -1
        return when (type) {
            1 -> {
                val values = table.u16(at + 4)
                move(glyphs[i], if (table.u16(at) == 1) at + 6 else at + 8 + covered * sizeOf(values), values)
                i + 1
            }
            2 -> pair(at, i, covered)
            4, 5, 6 -> attach(type, at, i, covered)
            else -> -1
        }
    }

    private fun sizeOf(values: Int) = 2 * values.countOneBits()

    private fun move(glyph: ShapedGlyph, record: Int, values: Int) {
        var at = record
        fun next(bit: Int) = if (values and bit != 0) table.i16(at).also { at += 2 } else 0
        glyph.offsetX += next(1)
        glyph.offsetY += next(2)
        glyph.advance += next(4)
    }

    private fun pair(at: Int, i: Int, covered: Int): Int {
        val other = next(i)
        if (other < 0) return -1
        val first = table.u16(at + 4)
        val second = table.u16(at + 6)
        val size = sizeOf(first) + sizeOf(second)
        val record = if (table.u16(at) == 1) {
            val set = at + table.u16(at + 10 + 2 * covered)
            val k = search(table.u16(set)) { table.u16(set + 2 + it * (2 + size)) - glyphs[other].id }
            if (k < 0) return -1
            set + 4 + k * (2 + size)
        } else {
            val own = table.classOf(at + table.u16(at + 8), glyphs[i].id)
            val its = table.classOf(at + table.u16(at + 10), glyphs[other].id)
            if (its == 0 || own >= table.u16(at + 12) || its >= table.u16(at + 14)) return -1
            at + 16 + (own * table.u16(at + 14) + its) * size
        }
        move(glyphs[i], record, first)
        move(glyphs[other], record + sizeOf(first), second)
        return if (second != 0) other + 1 else other
    }

    /** Puts a mark on a letter, on a part of a ligature, or on another mark. */
    private fun attach(type: Int, at: Int, i: Int, covered: Int): Int {
        val mark = glyphs[i]
        val under = if (type == ON_MARK) previous(i) else (i - 1 downTo 0).firstOrNull { glyphs[it].kind != ShapedGlyph.Kind.MARK } ?: -1
        if (under < 0) return -1
        val carrier = glyphs[under]
        if (type == ON_MARK && (carrier.kind != ShapedGlyph.Kind.MARK || !areTogether(carrier, mark))) return -1
        val number = table.covered(at + table.u16(at + 4), carrier.id)
        if (number < 0) return -1
        val classes = table.u16(at + 6)
        val marks = at + table.u16(at + 8)
        val record = marks + 2 + 4 * covered
        val anchors = at + table.u16(at + 10)
        val anchor = if (type == ON_LIGATURE) {
            val parts = anchors + table.u16(anchors + 2 + 2 * number)
            val count = table.u16(parts)
            if (count == 0) return -1
            val part = if (mark.ligature != 0 && mark.ligature == carrier.ligature && mark.part > 0) minOf(count, mark.part) else count
            table.u16(parts + 2 + 2 * ((part - 1) * classes + table.u16(record))).let { if (it == 0) 0 else parts + it }
        } else {
            table.u16(anchors + 2 + 2 * (number * classes + table.u16(record))).let { if (it == 0) 0 else anchors + it }
        }
        if (anchor == 0) return -1
        val own = marks + table.u16(record + 2)
        mark.offsetX = table.i16(anchor + 2) - table.i16(own + 2)
        mark.offsetY = table.i16(anchor + 4) - table.i16(own + 4)
        mark.carrier = carrier
        return i + 1
    }

    private fun areTogether(a: ShapedGlyph, b: ShapedGlyph) =
        (a.ligature == b.ligature && (a.ligature == 0 || a.part == b.part)) || (a.ligature != 0 && a.part == 0) ||
            (b.ligature != 0 && b.part == 0)

    private companion object {
        const val ON_LIGATURE = 5
        const val ON_MARK = 6
    }
}
