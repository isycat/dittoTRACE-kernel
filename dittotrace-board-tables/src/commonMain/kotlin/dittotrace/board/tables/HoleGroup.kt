package dittotrace.board.tables

import dittotrace.board.DrillFilter
import dittotrace.board.DrillMark
import dittotrace.board.DrillSymbols
import dittotrace.board.rules.BoardFacts

/** Holes that are made alike, and so have one row in a chart and one mark. */
internal class HoleGroup(val key: String, val holes: List<MachinedHole>) {
    val first: MachinedHole = holes.first()
}

/** The holes of a board that [filter] lets through, in groups as [symbols] has them, plated ones first and from thin to thick. */
internal fun holeGroups(holes: List<MachinedHole>, symbols: DrillSymbols, filter: DrillFilter = DrillFilter()): List<HoleGroup> =
    holes.filter { it.isIn(filter) }.groupBy { it.groupKey(symbols) }.map { (key, alike) -> HoleGroup(key, alike) }
        .sortedWith(compareBy({ !it.first.isPlated }, { it.first.diameter }, { it.key }))

/**
 * These with a mark for each of the [groups]. Those that have one keep it, as a drawing has to be approved again when marks change,
 * and others get the first that is free.
 */
internal fun DrillSymbols.withMarksFor(groups: List<HoleGroup>): DrillSymbols {
    val kept = if (keepsMarks) groups.mapNotNull { group -> marks[group.key]?.let { group.key to it } }.toMap() else emptyMap()
    val signs = kept.values.mapTo(HashSet()) { it.sign }
    val new = groups.filter { it.key !in kept }.associate { group -> group.key to DrillMark(freeSign(signs).also(signs::add)) }
    val all = marks + new
    return if (all == marks) this else copy(marks = all)
}

private fun DrillSymbols.freeSign(used: Set<DrillMark.Sign>): DrillMark.Sign {
    val shapes = (0 until MARK_SHAPES).asSequence().map { DrillMark.Shape(it) }
    val letters = LETTERS.asSequence().map { DrillMark.Letter(it) }
    val signs: Sequence<DrillMark.Sign> = when (policy) {
        DrillSymbols.Policy.SIZE_TEXT -> return DrillMark.SizeText
        DrillSymbols.Policy.LETTERS -> letters
        DrillSymbols.Policy.SHAPES -> shapes
        DrillSymbols.Policy.SHAPES_THEN_LETTERS -> shapes + letters
    }
    // Where there are no more, one is used again rather than none.
    return signs.find { it !in used } ?: if (policy == DrillSymbols.Policy.SHAPES) DrillMark.Shape(0) else DrillMark.Letter("?")
}

/** From A to Z, and then from AA to ZZ. */
private val LETTERS: List<String> = ('A'..'Z').map { "$it" }.let { single -> single + single.flatMap { a -> single.map { a + it } } }

/** The marks of all holes on the board, by the keys of their groups, also of those that the board does not know yet. */
internal fun BoardFacts.drillSymbols(holes: List<MachinedHole>): DrillSymbols =
    board.setup.drillSymbols.let { it.withMarksFor(holeGroups(holes, it)) }
