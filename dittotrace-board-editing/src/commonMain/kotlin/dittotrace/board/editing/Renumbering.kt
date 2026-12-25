package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.withMembers
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.matchesWildcards
import kotlin.math.abs

/** A way across the board as it is seen from the side that a footprint is on. */
enum class Heading { DOWN, UP, RIGHT, LEFT }

/** How the references of footprints on one side of the board are given. */
data class SideNumbering(
    /** The first number of each prefix. Null lets the back go on where the front ends. */
    val start: Int? = 1,
    /** What each reference gets in front, or loses where [losesPrefix]. */
    val prefix: String = "",
    val losesPrefix: Boolean = false,
)

/** How footprints get new numbers by where they are. */
data class Renumbering(
    /** The rows go [across], and the next row is [along] from the last. */
    val along: Heading = Heading.DOWN,
    val across: Heading = Heading.RIGHT,
    val front: SideNumbering = SideNumbering(),
    val back: SideNumbering = SideNumbering(start = null),
    /** Footprints whose places on this grid are the same row are in one. */
    val grid: Point = Point(DEFAULT_GRID, DEFAULT_GRID),
    /** Whether the place of the reference counts instead of that of the footprint. */
    val byText: Boolean = false,
    /** The footprints that get new numbers, null for all. */
    val only: Set<Uuid>? = null,
    val keepsLocked: Boolean = false,
    /** Prefixes whose footprints keep their references, or patterns of references that end in `*`. */
    val kept: List<String> = emptyList(),
    /** What references end in, by the path of the sheet. Empty where that is not in use, null where it is but not known. */
    val suffixes: Map<UuidPath, SheetSuffix>? = emptyMap(),
) {
    private companion object {
        const val DEFAULT_GRID = 1_000_000
    }
}

/** What came of new numbers. */
data class Renumbered(
    val board: Board,
    /** The footprints without a number in their reference, which keep it. */
    val unnumbered: List<Uuid>,
    /** The footprints that keep their reference as it does not end in the suffix of their sheet. */
    val unclear: List<Uuid>,
    /** References that more than one footprint would have. The board is unchanged where there are any. */
    val duplicates: Set<String>,
)

fun Board.renumbered(how: Renumbering): Renumbered = Renumberer(this, how).run()

/** The board where each of the footprints [ids] whose reference another one has too gets the next number that is free. */
fun Board.withDuplicatesRenumbered(ids: Collection<Uuid>): Board {
    val chosen = withMembers(ids).filter { items[it] is Footprint }
    val taken = HashSet<String>()
    items.forEach { handle, item -> if (item is Footprint && handle !in chosen) taken += item.reference }
    val changed = renumbered(chosen.map(items::get), taken)
    return edited { chosen.zip(changed) { handle, item -> set(handle, item) } }
}

private class Renumberer(private val board: Board, private val how: Renumbering) {
    private enum class State { CHANGES, UNNUMBERED, STAYS, UNCLEAR }

    /** The numbers of one prefix. */
    private class Counter(var last: Int) {
        val taken = HashSet<Int>()
    }

    private val footprints = board.all<Footprint>().toList()
    private val splits = splitReferences(footprints, how.suffixes)
    private val states = footprints.associateTo(LinkedHashMap()) { it.id to stateOf(it) }
    private val counters = HashMap<String, Counter>()

    /** The references that footprints have or got, and those of them that end in the suffix of a sheet. */
    private val taken = HashSet<String>()
    private val suffixed = HashSet<String>()
    private val bases = HashMap<Uuid, String>()

    private fun split(footprint: Footprint) = splits.getValue(footprint.id)

    fun run(): Renumbered {
        val families = footprints.filter { split(it).isShared }.groupBy { split(it).leader }
        families.values.forEach(::settle)
        footprints.forEach(::keep)
        val (back, front) = footprints.partition { it.isOnBack }
        number(front.sortedWith(order(isBack = false)), how.front, families)
        number(back.sortedWith(order(isBack = true)), how.back, families)

        val references = footprints.associate { footprint ->
            val isChanged = states[footprint.id] == State.CHANGES
            footprint.id to if (isChanged) bases.getValue(split(footprint).leader) + split(footprint).suffix else footprint.reference
        }
        val counted = footprints.filter { states[it.id] != State.UNNUMBERED }.groupingBy { references.getValue(it.id) }.eachCount()
        val duplicates = counted.filterValues { it > 1 }.keys
        val changed = if (duplicates.isNotEmpty()) {
            board
        } else {
            board.edited {
                board.items.forEach { handle, item ->
                    val new = references[item.id]
                    if (item is Footprint && new != item.reference) set(handle, item.withReference(checkNotNull(new)))
                }
            }
        }
        return Renumbered(changed, having(State.UNNUMBERED), having(State.UNCLEAR), duplicates)
    }

    private fun having(state: State): List<Uuid> = states.filterValues { it == state }.keys.toList()

    private fun isHeld(footprint: Footprint): Boolean = (footprint.isLocked && how.keepsLocked) || how.kept.any {
        if (it.endsWith('*')) matchesWildcards(it, footprint.reference) else it == prefixOf(footprint)
    }

    private fun prefixOf(footprint: Footprint): String = footprint.reference.takeWhile { !it.isDecimal() }

    private fun stateOf(footprint: Footprint): State = when {
        isHeld(footprint) -> State.STAYS
        footprint.reference.none(Char::isDecimal) -> State.UNNUMBERED
        how.only != null && footprint.id !in how.only -> State.STAYS
        split(footprint).isUnclear -> State.UNCLEAR
        else -> State.CHANGES
    }

    /** Copies that share a number all change where one does, unless one is held. */
    private fun settle(family: List<Footprint>) {
        val state = when {
            family.any(::isHeld) -> State.STAYS
            family.any { states[it.id] == State.CHANGES } -> State.CHANGES
            else -> states.getValue(split(family[0]).leader)
        }
        family.forEach { states[it.id] = state }
    }

    private fun keep(footprint: Footprint) {
        val state = states[footprint.id]
        if (state == State.CHANGES) return
        taken += footprint.reference
        if (split(footprint).suffix.isNotEmpty() || state == State.UNCLEAR) suffixed += footprint.reference
        if (state == State.UNNUMBERED) return
        val number = footprint.reference.dropWhile { !it.isDecimal() }.takeWhile(Char::isDecimal).toIntOrNull() ?: return
        counters.getOrPut(prefixOf(footprint)) { Counter(0) }.taken += number
    }

    /** The order in which the footprints on one side are met. */
    private fun order(isBack: Boolean): Comparator<Footprint> {
        val places = footprints.associate { it.id to placeOf(it) }
        fun along(way: Heading): Comparator<Footprint> = when (way) {
            Heading.DOWN -> compareBy { places.getValue(it.id).y }
            Heading.UP -> compareByDescending { places.getValue(it.id).y }
            Heading.RIGHT, Heading.LEFT -> if ((way == Heading.LEFT) == isBack) {
                compareBy { places.getValue(it.id).x }
            } else {
                compareByDescending { places.getValue(it.id).x }
            }
        }
        return along(how.along).then(along(how.across))
    }

    private fun placeOf(footprint: Footprint): Point {
        val text = if (how.byText) footprint.field(FootprintField.REFERENCE) else null
        val at = text?.let { footprint.transform.apply(it.text.at) } ?: footprint.at
        return Point(onGrid(at.x, how.grid.x), onGrid(at.y, how.grid.y))
    }

    private fun onGrid(value: Int, step: Int): Int {
        val rest = value % step
        val down = value - rest
        return if (abs(rest) <= step / 2) {
            down
        } else if (down < 0) {
            down - step
        } else {
            down + step
        }
    }

    private fun number(footprints: List<Footprint>, side: SideNumbering, families: Map<Uuid, List<Footprint>>) {
        if (footprints.isEmpty()) return
        val start = side.start
        if (start != null) counters.values.forEach { it.last = start - 1 }
        for (footprint in footprints) {
            if (states[footprint.id] != State.CHANGES || split(footprint).leader != footprint.id) continue
            val prefix = side.changed(prefixOf(footprint))
            val counter = counters.getOrPut(prefix) { Counter((start ?: 1) - 1) }
            val suffixes = families[footprint.id]?.map { split(it).suffix } ?: listOf(split(footprint).suffix)
            val number = generateSequence(counter.last + 1) { it + 1 }.first { it !in counter.taken && isFree("$prefix$it", suffixes) }
            val base = "$prefix$number"
            suffixes.mapTo(taken) { base + it }
            suffixes.filter { it.isNotEmpty() }.mapTo(suffixed) { base + it }
            bases[footprint.id] = base
            counter.last = number
        }
    }

    /** With a digit for a suffix R1 may read as R12, so that references that end in one are compared whole. */
    private fun isFree(base: String, suffixes: List<String>) = suffixes.none { base + it in if (it.isEmpty()) suffixed else taken }

    private fun SideNumbering.changed(old: String): String = when {
        losesPrefix -> old.removePrefix(prefix)
        old.startsWith(prefix) -> old
        else -> prefix + old
    }
}
