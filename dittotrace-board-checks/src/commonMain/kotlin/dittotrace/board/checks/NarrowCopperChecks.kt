package dittotrace.board.checks

import dittotrace.board.CURVE_ERROR
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.leastValues
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.geometry.Angle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.cos
import dittotrace.geometry.fracture
import dittotrace.geometry.necks
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import kotlin.math.abs
import kotlin.math.sqrt

/** Copper that ends in a point so sharp that it can come off the board. */
internal object SliverCheck : CopperCheck() {
    override val finds = listOf(BoardCheck.COPPER_SLIVER)
    override val isByNet: Boolean get() = false

    override fun check(piece: CopperPiece, desk: Desk) {
        val layer = piece.layer
        val copper = PolygonSet()
        for (item in piece.items) {
            if (item is ZoneItem) {
                item.item.fills[layer]?.let { copper.add(it.polygons) }
            } else {
                item.addTo(copper, layer, 0, ROUGH_ERROR, ErrorSide.INSIDE)
            }
        }
        copper.simplify()
        for (polygon in copper.polygons) {
            forEachSliver(polygon.outline) { at ->
                desk.report(BoardCheck.COPPER_SLIVER, emptyList(), Place(at), layer, desk.scope.facts.layerName(layer))
            }
        }
    }

    override fun reach(scope: CheckScope): Int = TOUCH

    /** Things that touch are less than this apart, however they were rounded. */
    private const val TOUCH = 1_000
    private const val ROUGH_ERROR = 20_000

    /** How much narrower than this the end of a sliver may be: that is what every drawn corner has. */
    private const val WIDTH = 80_000L
    private const val LEAST_LENGTH = 800
    private const val FEWEST_CORNERS = 5
    private const val FLOAT_STEP = 1.1920929e-7

    /** Twice the cosine of 20 degrees. */
    private val SHARPEST = 2 * Angle(20.0).cos()

    private inline fun forEachSliver(outline: Polyline, action: (Point) -> Unit) {
        val count = outline.size
        if (count <= FEWEST_CORNERS) return
        var k = 0
        while (k < count) {
            val before = outline[(count + k - 1) % count]
            var next = (k + 1) % count
            var corner = outline[k]
            var step = 1
            while (isShort(before - corner) && step < count) corner = outline[(k + step++) % count]
            if (step >= count) return
            var ahead = 1
            while (isShort(outline[next] - corner) && ahead < count) next = (k + ahead++) % count
            val after = outline[next]
            if (isSharp(before, corner, after) && isInside(outline, (count + k - 1) % count, next)) action(corner)
            k += step
        }
    }

    private fun isShort(way: Point): Boolean = abs(way.x) < LEAST_LENGTH && abs(way.y) < LEAST_LENGTH

    private fun isSharp(before: Point, corner: Point, after: Point): Boolean {
        val a = before - corner
        val b = after - corner
        if (a.dot(b) <= 0) return false
        val wide = (after - before).squaredLength
        if (wide <= WIDTH * WIDTH) return false
        val armA = a.squaredLength.toDouble()
        val armB = b.squaredLength.toDouble()
        val cosine = abs((wide.toDouble() - armA - armB) / (sqrt(armA) * sqrt(armB)))
        return cosine > SHARPEST && 2 - cosine > FLOAT_STEP
    }

    /** Whether the line from corner [a] towards corner [b] starts out inside the [outline]. */
    private fun isInside(outline: Polyline, a: Int, b: Int): Boolean {
        val before = outline[(outline.size + a - 1) % outline.size]
        val at = outline[a]
        val after = outline[(a + 1) % outline.size]
        val to = outline[b]
        return if (turn(before, at, after) < 0) {
            turn(at, to, after) >= 0 && turn(at, before, to) >= 0
        } else {
            turn(at, to, before) < 0 || turn(at, after, to) < 0
        }
    }

    private fun turn(p: Point, q: Point, r: Point): Long = -(q - p).cross(r - q)
}

/** Copper of a net that is held together by less than a rule asks for. */
internal object ConnectionWidthCheck : CopperCheck() {
    override val finds = listOf(BoardCheck.CONNECTION_WIDTH)
    override val kinds = listOf(ConstraintKind.CONNECTION_WIDTH)
    override val isByNet: Boolean get() = true

    private const val EXTRA = 500

    /** What is named with a narrow place is as far from it at most as the place should be wide. */
    override fun reach(scope: CheckScope): Int = 2 * (widths(scope).maxOf { it.first } + CURVE_ERROR + EXTRA)

    override fun isNeeded(scope: CheckScope): Boolean = widths(scope).isNotEmpty()

    /** The widths that are asked for, each with the width that is looked for, which leaves room for curves drawn as lines. */
    private fun widths(scope: CheckScope): List<Pair<Int, Int>> {
        val slack = 2 * (Desk.EPSILON + scope.settings.maxError + EXTRA)
        return scope.book.leastValues(ConstraintKind.CONNECTION_WIDTH).map { it to it - slack }.filter { it.second > 0 }
    }

    override fun check(piece: CopperPiece, desk: Desk) {
        val layer = piece.layer
        val own = piece.items.filter {
            it is ZoneItem ||
                ((it is TrackItem || it is ViaItem || it is PadItem) && desk.scope.hasRing(it, layer))
        }
        // One thing by itself is as wide as it was made, but for the fill of a zone.
        if (own.none { it is ZoneItem } && own.size < 2) return
        val copper = PolygonSet()
        for (item in own) {
            if (item is ZoneItem) {
                item.item.fills[layer]?.let { copper.add(it.polygons) }
            } else {
                item.addTo(copper, layer, 0, CURVE_ERROR, ErrorSide.OUTSIDE)
            }
        }
        copper.fracture()
        for ((least, width) in widths(desk.scope)) {
            for (polygon in copper.polygons) for (neck in polygon.outline.necks(width)) check(neck, least, own, layer, desk)
        }
    }

    private fun check(neck: Segment, least: Int, items: List<PlacedItem>, layer: Layer, desk: Desk) {
        val at = neck.center
        val near = items.filter { it.isNear(at, least, layer, desk) }
        val (zones, others) = near.partition { it is ZoneItem }
        val parts = others.sortedBy { it.item.id } + zones
        if (parts.isEmpty()) return
        val verdict = desk.verdict(ConstraintKind.CONNECTION_WIDTH, parts[0], parts.getOrNull(1), layer)
        if (verdict.floor != least) return
        val detail = verdict.broken("minimum connection width", least, neck.length)
        val name = desk.scope.facts.layerName(layer)
        desk.report(
            BoardCheck.CONNECTION_WIDTH,
            parts,
            Place(at, Violation.Span(neck.a, neck.b)),
            layer,
            detail,
            verdict.rule,
            "${BoardCheck.CONNECTION_WIDTH.title} ($detail) ($name)",
        )
    }

    private fun PlacedItem.isNear(at: Point, width: Int, layer: Layer, desk: Desk): Boolean = when {
        !box.inflated(width).contains(at) -> false
        this is ZoneItem -> desk.scope.fill(this, layer)?.contains(at, width) == true
        else -> covers(at, width)
    }
}
