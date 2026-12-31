package dittotrace.board.fixes

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.ItemKey
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.checks.Violation
import dittotrace.board.editing.MoveItems
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.resized
import dittotrace.routing.RouteMode
import dittotrace.routing.Router
import dittotrace.routing.RoutingSettings
import dittotrace.routing.startDrag
import kotlin.random.Random

/** Moves things that are too near to each other apart, a little at first and in the direction that leads away. */
internal class Mover(private val book: RuleBook) {
    private val board: Board get() = book.facts.board
    private val router by lazy { Router(book, RoutingSettings(mode = RouteMode.MARK_OBSTACLES), Random(SEED)) }

    fun tries(violation: Violation): Sequence<Try> {
        if (violation.check !in OF_GAPS) return emptySequence()
        val movable = violation.items.mapNotNull { movable(it, violation) }.distinctBy { it.item.key }.sortedBy { it.kind }
        val lack = lack(violation)
        return MODES.asSequence().flatMap { mode ->
            STEPS.asSequence().flatMap { step -> movable.asSequence().map { it to (lack * step).toInt() } }.flatMap { (it, length) ->
                it.ways().asSequence().mapNotNull { way -> it.moved(way.resized(length), mode) }
            }
        }
    }

    /** Something that can move, held at [at], with the way that leads [away] from what it is too near to. */
    private inner class Movable(val item: PlacedItem, val kind: Fix.Kind, val at: Point, val away: Point) {
        fun ways(): List<Point> {
            val track = item.item as? TrackSegment
            val all = if (track == null) WAYS else (track.end - track.start).let { listOf(Point(-it.y, it.x), Point(it.y, -it.x)) }
            val nearest = all.filter { it != Point.ZERO }.sortedByDescending { it.resized(UNIT).dot(away) }
            return nearest.filter { it.dot(away) >= 0 }
        }

        fun moved(by: Point, mode: RouteMode): Try? {
            val moved = when {
                kind != Fix.Kind.MOVE_TEXT -> dragged(by, mode)
                mode == RouteMode.MARK_OBSTACLES -> board.changedBy(MoveItems(mapOf(item.key to by)))
                else -> null
            }
            return moved?.let { Try(kind, it) }
        }

        private fun dragged(by: Point, mode: RouteMode): Board? {
            router.sync(book)
            router.settings = router.settings.copy(mode = mode)
            if (router.startDrag(at, listOf(item)) != null) return null
            val isDone = router.move(at + by) && router.fix(at + by, isLast = true)
            return if (isDone) router.commit() else null
        }
    }

    private fun movable(key: ItemKey, violation: Violation): Movable? {
        val item = book.facts.view[key] ?: return null
        val away = violation.span?.let { span ->
            if (item.isNearer(span.from, span.to)) span.from - span.to else span.to - span.from
        } ?: (item.box.center - violation.at)
        val part = item as? FootprintItem ?: item.parent
        val isFree = !item.item.isLocked && part?.item?.isLocked != true
        return when (val own = item.item) {
            is Via -> Movable(item, Fix.Kind.MOVE_VIA, own.at, away)
            is Track -> Movable(item, Fix.Kind.MOVE_TRACK, own.held(violation), away)
            is BoardText -> Movable(item, Fix.Kind.MOVE_TEXT, own.at, away)
            else -> part?.let { Movable(it, Fix.Kind.MOVE_PART, it.item.at, away) }
        }?.takeIf { isFree }
    }

    /** Where to take hold of a track: near the fault, but not at its end, where only a corner would move. */
    private fun Track.held(violation: Violation): Point {
        val at = Segment(start, end).nearestPoint(violation.span?.from ?: violation.at)
        val middle = (start + end) / 2
        return if (at == start || at == end || this !is TrackSegment) middle else at
    }

    private fun PlacedItem.isNearer(a: Point, b: Point): Boolean = covers(a, NEAR) || !covers(b, NEAR)

    /** How much is missing to the gap that the rule asks for. */
    private fun lack(violation: Violation): Int {
        val span = violation.span ?: return USUAL_LACK
        val least = violation.rule?.constraints?.mapNotNull { it.limits.least }?.maxOrNull() ?: return USUAL_LACK
        return (least - (span.to - span.from).length + SPARE).coerceIn(SPARE, MOST_LACK)
    }

    private companion object {
        /** What moves may help with, where nothing is of a wrong size. */
        val OF_GAPS = setOf(
            BoardCheck.CLEARANCE,
            BoardCheck.CREEPAGE,
            BoardCheck.SHORT,
            BoardCheck.HOLE_CLEARANCE,
            BoardCheck.HOLE_TO_HOLE,
            BoardCheck.EDGE_CLEARANCE,
            BoardCheck.NOT_ALLOWED,
            BoardCheck.COURTYARDS_OVERLAP,
            BoardCheck.PLATED_HOLE_IN_COURTYARD,
            BoardCheck.BARE_HOLE_IN_COURTYARD,
            BoardCheck.MASK_BRIDGE,
            BoardCheck.SILK_CLEARANCE,
            BoardCheck.SILK_OVER_MASK,
            BoardCheck.SILK_EDGE_CLEARANCE,
        )

        /** First nothing else moves, then what is in the way does. */
        val MODES = listOf(RouteMode.MARK_OBSTACLES, RouteMode.SHOVE)
        val STEPS = listOf(1.0, 1.5, 2.5, 5.0, 10.0)
        val WAYS = listOf(-1, 0, 1).flatMap { x -> listOf(-1, 0, 1).map { y -> Point(x, y) } }.filter { it != Point.ZERO }
            .map { it * 1000 }
        const val UNIT = 1000
        const val SPARE = 5_000
        const val USUAL_LACK = 100_000
        const val MOST_LACK = 2_000_000
        const val NEAR = 10_000
        const val SEED = 1
    }
}
