package dittotrace.outlinefont

private const val BEFORE = 0
private const val INPUT = 1
private const val AFTER = 2
private const val SIDES = 3

// How the glyphs of a rule are named.
private const val BY_GLYPH = 1
private const val BY_CLASS = 2
private const val BY_COVERAGE = 3

/** Whether a glyph on one side of the place is the one that the value of a rule stands for. */
private typealias Fits = (Int, Int, ShapedGlyph) -> Boolean

/** The numbers of the glyphs from [i] on that [fits] the second to the last of [count] things; null if some do not. */
internal inline fun LayoutRules.matched(i: Int, count: Int, fits: (Int, ShapedGlyph) -> Boolean): IntArray? {
    val places = IntArray(count)
    places[0] = i
    for (k in 1 until count) {
        val next = next(places[k - 1])
        if (next < 0 || !fits(k, glyphs[next])) return null
        places[k] = next
    }
    return places
}

/** Whether the glyphs before [i], going back, fit the things that the list at [list] has. */
internal inline fun LayoutRules.fitsBefore(i: Int, list: Int, fits: (Int, ShapedGlyph) -> Boolean): Boolean {
    var place = i
    for (k in 1..table.u16(list)) {
        place = previous(place)
        if (place < 0 || !fits(list + 2 * k, glyphs[place])) return false
    }
    return true
}

internal inline fun LayoutRules.fitsAfter(i: Int, list: Int, fits: (Int, ShapedGlyph) -> Boolean): Boolean {
    var place = i
    for (k in 1..table.u16(list)) {
        place = next(place)
        if (place < 0 || !fits(list + 2 * k, glyphs[place])) return false
    }
    return true
}

/** Rules that act where glyphs stand among certain others. A chained one looks at those around them too. */
internal fun LayoutRules.inContext(at: Int, i: Int, isChained: Boolean, depth: Int): Int = when (table.u16(at)) {
    BY_GLYPH -> byGlyph(at, i, isChained, depth)
    BY_CLASS -> byClass(at, i, isChained, depth)
    BY_COVERAGE -> byCoverage(at, i, isChained, depth)
    else -> -1
}

private fun LayoutRules.byGlyph(at: Int, i: Int, isChained: Boolean, depth: Int): Int {
    val covered = table.covered(at + table.u16(at + 2), glyphs[i].id)
    if (covered < 0) return -1
    val sets = at + 6
    return anyOf(at + table.u16(sets + 2 * covered), i, isChained, depth) { _, value, other -> value == other.id }
}

private fun LayoutRules.byClass(at: Int, i: Int, isChained: Boolean, depth: Int): Int {
    val glyph = glyphs[i].id
    if (table.covered(at + table.u16(at + 2), glyph) < 0) return -1
    // A chained rule has classes of its own for each side.
    val classesAt = at + 4
    val classes = IntArray(SIDES) { at + table.u16(classesAt + if (isChained) 2 * it else 0) }
    val sets = classesAt + if (isChained) 2 * SIDES else 2
    val own = table.classOf(classes[INPUT], glyph)
    val set = if (own < table.u16(sets)) table.u16(sets + 2 + 2 * own) else 0
    if (set == 0) return -1
    return anyOf(at + set, i, isChained, depth) { side, value, other -> table.classOf(classes[side], other.id) == value }
}

private fun LayoutRules.byCoverage(at: Int, i: Int, isChained: Boolean, depth: Int): Int {
    val fits: Fits = { _, value, other -> table.covered(at + value, other.id) >= 0 }
    if (isChained) return chained(at + 2, i, hasFirst = true, depth, fits)
    val count = table.u16(at + 2)
    val actions = at + 4
    val named = at + 6
    val places = matchedAll(named, i, count, fits) ?: return -1
    return act(places, named + 2 * count, table.u16(actions), depth)
}

/** As [matched], where the values from [named] on name the first glyph too. */
private fun LayoutRules.matchedAll(named: Int, i: Int, count: Int, fits: Fits): IntArray? {
    if (count == 0 || !fits(INPUT, table.u16(named), glyphs[i])) return null
    return matched(i, count) { k, other -> fits(INPUT, table.u16(named + 2 * k), other) }
}

private fun LayoutRules.anyOf(set: Int, i: Int, isChained: Boolean, depth: Int, fits: Fits): Int {
    for (k in 0 until table.u16(set)) {
        val rule = table.listed(set, k)
        val next = if (isChained) chained(rule, i, hasFirst = false, depth, fits) else plain(rule, i, depth, fits)
        if (next >= 0) return next
    }
    return -1
}

private fun LayoutRules.plain(rule: Int, i: Int, depth: Int, fits: Fits): Int {
    val count = table.u16(rule)
    if (count == 0) return -1
    val places = matched(i, count) { k, other -> fits(INPUT, table.u16(rule + 2 + 2 * k), other) } ?: return -1
    return act(places, rule + 2 + 2 * count, table.u16(rule + 2), depth)
}

/** [hasFirst] says that the rule names the first glyph too. */
private fun LayoutRules.chained(rule: Int, i: Int, hasFirst: Boolean, depth: Int, fits: Fits): Int {
    val input = rule + 2 + 2 * table.u16(rule)
    val count = table.u16(input)
    if (count == 0) return -1
    val named = input + if (hasFirst) 2 else 0
    val places = if (hasFirst) {
        matchedAll(named, i, count, fits)
    } else {
        matched(i, count) { k, other -> fits(INPUT, table.u16(named + 2 * k), other) }
    }
    val after = named + 2 * count
    val isAmong = places != null && fitsBefore(i, rule) { at, other -> fits(BEFORE, table.u16(at), other) } &&
        fitsAfter(places.last(), after) { at, other -> fits(AFTER, table.u16(at), other) }
    if (!isAmong) return -1
    val actions = after + 2 + 2 * table.u16(after)
    return act(places, actions + 2, table.u16(actions), depth)
}

/** Does what a rule says for the glyphs at [places], which move as glyphs come and go. */
private fun LayoutRules.act(places: IntArray, actions: Int, count: Int, depth: Int): Int {
    val now = places.toMutableList()
    var end = places.last() + 1
    for (k in 0 until count) {
        val action = actions + 4 * k
        val which = table.u16(action)
        if (which >= now.size) continue
        val before = glyphs.size
        apply(table.u16(action + 2), now[which], depth + 1)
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
