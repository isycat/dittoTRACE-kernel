package dittotrace.board.checks

import dittotrace.board.Via
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.ThickSegment
import kotlin.math.max

/** Whether drilled holes keep off each other. Those of microvias are not drilled, so two of them can be at any distance. */
internal object HoleCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.HOLE_TO_HOLE, BoardCheck.HOLES_AT_ONE_PLACE)
    override val kinds = listOf(ConstraintKind.HOLE_TO_HOLE)

    override fun isNeeded(scope: CheckScope): Boolean = reach(scope) > 0

    override fun reach(scope: CheckScope): Int = scope.reach(ConstraintKind.HOLE_TO_HOLE)

    override fun check(item: PlacedItem, desk: Desk) {
        val hole = item.widestHole ?: return
        desk.scope.view.forEachDrilled(hole.box.inflated(reach(desk.scope))) { other ->
            if (!desk.isMine(other) || (item.isMicrovia && other.isMicrovia)) return@forEachDrilled
            if (item is ViaItem && other is ViaItem && !item.layers.copper.intersects(other.layers)) return@forEachDrilled
            if (item.item.id <= other.item.id) check(item, hole, other, desk) else check(other, other.widestHole!!, item, desk)
        }
    }

    private val PlacedItem.isMicrovia: Boolean get() = (this as? ViaItem)?.item?.kind == Via.Kind.MICRO

    private fun check(a: PlacedItem, hole: ThickSegment, b: PlacedItem, desk: Desk) {
        val other = checkNotNull(b.widestHole)
        val center = hole.segment.center
        if ((center - other.segment.center).squaredLength < Desk.EPSILON.toLong() * Desk.EPSILON) {
            desk.report(BoardCheck.HOLES_AT_ONE_PLACE, listOf(a, b), Place(center, Violation.Span(center, center)))
            return
        }
        val distance = max(0, hole.segment.distanceTo(other.segment) - hole.width / 2 - other.width / 2)
        val verdict = desk.verdict(ConstraintKind.HOLE_TO_HOLE, a, b)
        if (verdict.isIgnored || distance >= max(0, verdict.floor - Desk.EPSILON)) return
        val place = desk.between(hole, other, distance, center)
        desk.report(
            BoardCheck.HOLE_TO_HOLE,
            listOf(a, b),
            place,
            detail = verdict.broken("min", verdict.floor, distance),
            rule = verdict.rule,
        )
    }
}
