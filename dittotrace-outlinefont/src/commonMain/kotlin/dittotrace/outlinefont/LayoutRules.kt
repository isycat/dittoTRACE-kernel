package dittotrace.outlinefont

/** A feature of a font that a text asks for; one with a [form] acts only on the glyphs that have that bit. */
internal data class Feature(val tag: String, val form: Int = 0)

/** The rules of an OpenType table that change the glyphs of a text, or their places. */
internal abstract class LayoutRules(
    internal val table: FontTable,
    protected val definitions: GlyphDefinitions,
    private val extension: Int,
) {
    internal var glyphs: MutableList<ShapedGlyph> = ArrayList()
        private set
    private var marks = 0
    private var set = 0
    private var steps = 0
    private val lookups = table.u16(LOOKUPS_AT)
    private val features = table.u16(FEATURES_AT)

    /** Applies the rule of the kind [type] at [at] to the glyph with the number [i]; returns the number to go on from, or -1. */
    protected abstract fun apply(type: Int, at: Int, i: Int, depth: Int): Int

    protected open fun isBackward(type: Int): Boolean = false

    /** The place of what the font says of the first of the [scripts] that it knows; 0 if it knows none. */
    private fun system(scripts: List<String>): Int {
        val list = table.u16(SCRIPTS_AT)
        if (list == 0) return 0
        val known = (0 until table.u16(list)).associate { table.tag(record(list, it)) to list + table.u16(record(list, it) + TAG) }
        val script = scripts.firstNotNullOfOrNull { known[it] } ?: return 0
        return if (table.u16(script) == 0) 0 else script + table.u16(script)
    }

    /** The place of record [i] of a list: a tag, and how far from the list the thing with that tag is. */
    private fun record(list: Int, i: Int) = list + 2 + (TAG + 2) * i

    private fun tag(feature: Int) = table.tag(record(features, feature))

    private fun featuresOf(system: Int): List<Int> {
        val list = system + 4
        return (1..table.u16(list)).map { table.u16(list + 2 * it) }
    }

    fun has(tag: String, scripts: List<String>): Boolean = system(scripts).let { at -> at != 0 && featuresOf(at).any { tag(it) == tag } }

    /** Gives [run] what the [wanted] features do, in the order that the font has its rules in. */
    fun apply(run: MutableList<ShapedGlyph>, scripts: List<String>, wanted: List<Feature>) {
        val system = system(scripts)
        if (system == 0) return
        glyphs = run
        steps = 0
        val forms = HashMap<Int, Int>()
        fun use(feature: Int, form: Int) {
            val at = features + table.u16(record(features, feature) + TAG)
            for (i in 1..table.u16(at + 2)) {
                val lookup = table.u16(at + 2 + 2 * i)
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

    private fun place(lookup: Int) = table.listed(lookups, lookup)

    private fun typeOf(lookup: Int): Int {
        val at = place(lookup)
        val type = table.u16(at)
        val firstRule = at + 6
        return if (type == extension) table.u16(at + table.u16(firstRule) + 2) else type
    }

    internal fun apply(lookup: Int, i: Int, depth: Int): Int {
        if (depth > DEEPEST || lookup >= table.u16(lookups) || i >= glyphs.size) return -1
        val at = place(lookup)
        val type = table.u16(at)
        val count = table.u16(at + 4)
        val before = marks
        val setBefore = set
        marks = table.u16(at + 2)
        val rules = at + 6
        set = if (marks and GlyphDefinitions.SEES_SET != 0) table.u16(rules + 2 * count) else 0
        var next = -1
        if (!isPassedOver(glyphs[i])) {
            var k = 0
            while (next < 0 && k < count && ++steps < MOST_STEPS) {
                val rule = at + table.u16(rules + 2 * k++)
                val farPlace = rule + 4
                next =
                    if (type == extension) apply(table.u16(rule + 2), rule + table.u32(farPlace), i, depth) else apply(type, rule, i, depth)
            }
        }
        marks = before
        set = setBefore
        return next
    }

    private fun isPassedOver(glyph: ShapedGlyph) = glyph.isUnseen || definitions.isPassedOver(glyph, marks, set)

    /** The next glyph that the rule sees after number [i], or before it; -1 where there is none. */
    internal fun next(i: Int): Int = following(i, 1)

    internal fun previous(i: Int): Int = following(i, -1)

    private fun following(i: Int, step: Int): Int {
        var k = i + step
        while (k in glyphs.indices && isPassedOver(glyphs[k])) {
            if (glyphs[k].splits) return -1
            k += step
        }
        return if (k in glyphs.indices) k else -1
    }

    private companion object {
        const val ALWAYS = -1
        const val NOTHING = 0xffff
        const val DEEPEST = 6
        const val MOST_STEPS = 1_000_000

        // Where a table says how far away its lists are.
        const val SCRIPTS_AT = 4
        const val FEATURES_AT = 6
        const val LOOKUPS_AT = 8
        const val TAG = FontTable.TAG_SIZE
    }
}
