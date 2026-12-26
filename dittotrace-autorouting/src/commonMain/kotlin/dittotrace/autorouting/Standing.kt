package dittotrace.autorouting

import dittotrace.board.Generator
import dittotrace.board.ItemKey
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.Violation
import dittotrace.board.connectivity.Gap
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.zones.ZoneFiller
import dittotrace.geometry.Box
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid

/** What the work is about: the nets that are routed, and what of the board it may take up again. */
internal class Scope(book: RuleBook, val options: AutoRouteOptions) {
    /** The rules with none of those checked that routes have no part in. */
    val book: RuleBook = RuleBook(
        book.facts,
        book.settings.copy(
            severities = BoardCheck.entries.associateWith { if (it in WATCHED) book.settings.severity(it) else Severity.IGNORED },
        ),
        book.userRules,
    )

    /** Whether pieces of zones that join nothing count as wrong on this board. */
    val mindsIslands: Boolean = book.settings.severity(BoardCheck.ISOLATED_COPPER) != Severity.IGNORED
    private val board = book.facts.board
    val nets: List<Int> = board.nets.table.handles.toList().filter { it > 0 && options.nets?.contains(it) != false }
    private val chosen = nets.toHashSet()
    private val firstReport = BoardReport.of(this.book)
    private val known = firstReport.violations.mapTo(HashSet(), ::keyOf)
    private val fixed: Set<Uuid> = HashSet<Uuid>().also { fixed ->
        if (options.movesOld) board.all<Generator>().forEach { fixed += it.members }
    }

    fun first(): Standing = Standing(this, book, firstReport)

    /** Whether [item] may be taken out again. */
    fun isOurs(item: PlacedItem): Boolean = when {
        item !is TrackItem && item !is ViaItem -> false
        item.item.id !in board.handles -> true
        else -> options.movesOld && item.net in chosen && !item.item.isLocked && item.item.id !in fixed
    }

    /** What is wrong with a board that was not wrong with the first one. */
    fun newFaults(report: BoardReport): List<Violation> = report.violations.filter { it.exclusion == null && keyOf(it) !in known }

    private fun keyOf(fault: Violation): Any = fault.check to fault.ids.toSet()

    val oldVias: Int = board.all<Via>().size

    /** How many vias there may be on the whole board. */
    val mostVias: Int = options.mostVias?.let { oldVias + it } ?: Int.MAX_VALUE

    /** What it takes to route [nets] in [area], or all over where that is empty. */
    fun task(
        nets: Collection<Int> = this.nets,
        area: Box = options.area ?: Box.EMPTY,
        fineness: Int = USUAL_FINENESS,
        care: Int = 1,
    ): Task = Task(this, nets, area, Effort(fineness, care))

    companion object {
        private const val USUAL_FINENESS = 2

        /** What can only be set right by making whole nets longer or shorter. */
        private val LENGTHS = setOf(
            BoardCheck.LENGTH,
            BoardCheck.SKEW,
            BoardCheck.PAIR_UNCOUPLED,
            BoardCheck.PAIR_GAP,
            BoardCheck.STUB_LENGTH,
            BoardCheck.VIA_COUNT,
        )

        /** What routes can break and other routes can mend. */
        private val MENDABLE = setOf(
            BoardCheck.SHORT, BoardCheck.NOT_ALLOWED, BoardCheck.CLEARANCE, BoardCheck.CREEPAGE, BoardCheck.TRACKS_CROSSING,
            BoardCheck.EDGE_CLEARANCE, BoardCheck.COPPER_OUTSIDE_BOARD, BoardCheck.STARVED_THERMAL, BoardCheck.HOLE_CLEARANCE,
            BoardCheck.HOLE_TO_HOLE, BoardCheck.HOLES_AT_ONE_PLACE, BoardCheck.CONNECTION_WIDTH, BoardCheck.TRACK_WIDTH,
            BoardCheck.TRACK_ANGLE, BoardCheck.TRACK_SEGMENT_LENGTH, BoardCheck.ANNULAR_WIDTH, BoardCheck.HOLE_SIZE,
            BoardCheck.VIA_DIAMETER, BoardCheck.HOLE_ASPECT_RATIO, BoardCheck.ASSERTION_FAILURE, BoardCheck.GENERIC_WARNING,
            BoardCheck.GENERIC_ERROR, BoardCheck.MASK_BRIDGE,
        )

        /** What is wrong in the end is told, but mended by other means, where it can be. */
        private val LEFT_OVER = setOf(BoardCheck.ISOLATED_COPPER, BoardCheck.DANGLING_TRACK, BoardCheck.DANGLING_VIA)
        private val WATCHED = MENDABLE + LENGTHS + LEFT_OVER

        val Violation.isMendable: Boolean get() = check in MENDABLE
    }
}

/** A state of the board under work: what is still missing there, and what is wrong with it. */
internal class Standing(private val scope: Scope, val book: RuleBook, private val report: BoardReport) {
    val gaps: List<Gap> = book.facts.connectivity.value.let { all -> scope.nets.flatMap { all.wiring(it).gaps } }

    /** All that is wrong because of the work. */
    val allFaults: List<Violation> = scope.newFaults(report)
    val faults: List<Violation> = allFaults.filter { with(Scope) { it.isMendable } }

    /** The pads that too few spokes join to a zone, with the layer of it. */
    val starved: Map<ItemKey, Layer> = buildMap {
        for (fault in faults) {
            if (fault.check == BoardCheck.STARVED_THERMAL) {
                for (key in fault.items) {
                    if (book.facts.view[key] is PadItem) put(key, fault.layer)
                }
            }
        }
    }

    /** The fewer the better. */
    val score: Int get() = gaps.size + faults.size

    /** How many of the faults are more than warnings. */
    val errors: Int = faults.count { it.severity == Severity.ERROR }
    val vias: Int get() = book.facts.board.all<Via>().size - scope.oldVias

    /** The standing with the board of [later], where the zones that its new items are in are filled again, or all if [isWhole]. */
    fun after(later: RuleBook, isWhole: Boolean = false): Standing {
        val filled = refilled(later, isWhole)
        return Standing(scope, filled, report.after(filled))
    }

    private fun refilled(later: RuleBook, isWhole: Boolean): RuleBook {
        if (later.facts.zones.none { it.item.rule == null }) return later
        val changed = ArrayList<Box>()
        later.facts.board.items.changesSince(book.facts.board.items) { handle, before, after ->
            val key = ItemKey(handle)
            if (before is Track || before is Via) book.facts.view[key]?.let { changed += it.box }
            if (after is Track || after is Via) later.facts.view[key]?.let { changed += it.box }
        }
        val fill = ZoneFiller(later).fill { zone -> isWhole || changed.any { it.inflated(NEAR).intersects(zone.box) } }
        return later.after(fill.board)
    }

    private companion object {
        /** A track farther than this from a zone does not change its fill. */
        const val NEAR = 1_000_000
    }
}
