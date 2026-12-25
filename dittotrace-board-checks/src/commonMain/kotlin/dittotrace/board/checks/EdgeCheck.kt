package dittotrace.board.checks

import dittotrace.board.BoardShape
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Verdict
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.shapes
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import dittotrace.geometry.collides
import dittotrace.geometry.nearestPoint
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.max

private val COPPER_OR_SILK = LayerSet.ALL_COPPER or LayerSet.SILK
private val EDGES = listOf(Layer.EDGE_CUTS, Layer.MARGIN)

/** Whether the item can be too near the edge of the board. */
private val PlacedItem.canBeAtEdge: Boolean get() = when (this) {
    is FootprintItem -> false
    is ZoneItem -> item.rule == null
    is PadItem -> !isAtEdge && !(item.kind == Pad.Kind.HOLE && item.layers.all { !it.isCopper || isAllHole(it) })
    is DrawnItem -> isVisible && form !is PictureForm && item !is ReferencePoint
    else -> true
} && layers.intersects(COPPER_OR_SILK)

/** The layers of silkscreen that the board has. */
internal val CheckScope.silk: LayerSet get() = board.layers.enabled and LayerSet.SILK

/** Whether the pad is meant to be cut by the edge. */
private val PadItem.isAtEdge: Boolean get() = item.role == Pad.Role.CASTELLATED || item.kind == Pad.Kind.EDGE_CONNECTOR

/** Whether copper and silkscreen keep off the edge of the board. Of all edges near an item it reports the nearest, but each for a track. */
internal object EdgeCheck : WatchfulCheck() {
    override val finds = listOf(BoardCheck.EDGE_CLEARANCE, BoardCheck.SILK_EDGE_CLEARANCE)
    override val kinds = listOf(ConstraintKind.EDGE_CLEARANCE, ConstraintKind.SILK_CLEARANCE)

    override fun reach(scope: CheckScope): Int = max(
        scope.reach(ConstraintKind.EDGE_CLEARANCE),
        scope.reach(ConstraintKind.SILK_CLEARANCE),
    )

    override fun watches(item: PlacedItem): Boolean = item.canBeAtEdge

    override fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet = when {
        EDGES.any { it in item.layers } || (item is PadItem && item.isAtEdge) -> COPPER_OR_SILK
        else -> LayerSet.NONE
    }

    override fun check(item: PlacedItem, desk: Desk) {
        if (!item.canBeAtEdge) return
        val before = desk.found.size
        if (item.layers.intersects(LayerSet.ALL_COPPER)) check(item, ConstraintKind.EDGE_CLEARANCE, BoardCheck.EDGE_CLEARANCE, desk)
        // A pad that is drawn on the silkscreen too has had its report.
        if (item.layers.intersects(desk.scope.silk) &&
            desk.found.size == before
        ) {
            check(item, ConstraintKind.SILK_CLEARANCE, BoardCheck.SILK_EDGE_CLEARANCE, desk)
        }
    }

    private fun check(item: PlacedItem, kind: ConstraintKind, check: BoardCheck, desk: Desk) {
        if (!desk.wants(check)) return
        val scope = desk.scope
        for (on in EDGES) {
            var nearest: Near? = null
            for (layer in scope.unlikeLayers(item)) {
                val shape = scope.copper(item, layer) ?: continue
                scope.view.forEach(on, item.box.inflated(scope.reach(kind))) { edge ->
                    val near = (edge as? DrawnItem)?.let { find(item, shape, layer, it, kind, desk) } ?: return@forEach
                    if (item is TrackItem) near.report(item, check, desk) else nearest = nearest?.takeIf { it <= near } ?: near
                }
            }
            nearest?.report(item, check, desk)
        }
    }

    private fun find(item: PlacedItem, shape: Shape, layer: Layer, edge: DrawnItem, kind: ConstraintKind, desk: Desk): Near? {
        val line = edge.edgeShape() ?: return null
        val verdict = desk.verdict(kind, edge, item)
        if (verdict.isIgnored || verdict.floor < 0) return null
        val clearance = max(0, verdict.floor - Desk.EPSILON)
        val contact = desk.contact
        val fill = (item as? ZoneItem)?.let { desk.scope.fill(it, layer) }
        val isNear = if (fill != null) fill.collides(line, clearance, contact) else shape.collides(line, clearance, contact)
        if (!isNear || (item is TrackItem && isInCutHole(contact.at, desk.scope))) return null
        val distance = contact.distance
        return Near(edge, layer, distance, verdict, desk.between(line, shape, distance, contact.at))
    }

    /** Whether [at] is where the edge cuts through a hole, whose copper goes on beyond it. */
    private fun isInCutHole(at: Point, scope: CheckScope): Boolean {
        var isFound = false
        scope.view.forEachDrilled(Box.ofCorners(at, at)) {
            if (it is PadItem && it.item.role == Pad.Role.CASTELLATED && it.hole!!.collides(at, 0)) isFound = true
        }
        return isFound
    }

    private class Near(val edge: PlacedItem, val layer: Layer, val distance: Int, val verdict: Verdict, val place: Place) :
        Comparable<Near> {
        override fun compareTo(other: Near): Int = compareValuesBy(this, other, { it.distance }, { it.edge.key }, { it.layer.id })

        fun report(item: PlacedItem, check: BoardCheck, desk: Desk) {
            val detail = if (verdict.floor > 0) verdict.broken("clearance", verdict.floor, distance) else ""
            desk.report(check, listOf(edge, item), place, layer, detail, verdict.rule)
        }
    }
}

/** What of a shape on the edge of the board, or on its margin, is not to be come near to. The edge itself has no width. */
internal fun DrawnItem.edgeShape(): Shape? {
    val drawn = item as? BoardShape ?: return null
    if (Layer.EDGE_CUTS !in layers) return shape(Layer.MARGIN)
    val parts = drawn.graphic.copy(stroke = drawn.graphic.stroke.copy(width = 0)).shapes(EDGE_ERROR)
    return parts.singleOrNull() ?: CompoundShape(parts)
}

private const val EDGE_ERROR = 1_000

/** Whether copper is on the board at all, and silkscreen not half beyond its edge without being near it at any point. */
internal object OutlineCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.COPPER_OUTSIDE_BOARD, BoardCheck.SILK_EDGE_CLEARANCE)
    override val kinds = listOf(ConstraintKind.SILK_CLEARANCE)

    override fun isNeeded(scope: CheckScope): Boolean = scope.outline != null

    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean = scope.outline !== older.outline

    override fun check(item: PlacedItem, desk: Desk) {
        if (!item.canBeAtEdge) return
        if (item !is ZoneItem && item.layers.intersects(LayerSet.ALL_COPPER)) checkIsOnBoard(item, desk)
        if (item.layers.intersects(desk.scope.silk)) checkIsNotAcross(item, desk)
    }

    private fun checkIsOnBoard(item: PlacedItem, desk: Desk) {
        val outline = checkNotNull(desk.scope.outline)
        val layers = desk.scope.unlikeLayers(item)
        val isOnBoard = item.box.intersects(outline.box) &&
            layers.any { layer -> desk.scope.copper(item, layer)?.let(outline::meets) == true }
        if (!isOnBoard) desk.report(BoardCheck.COPPER_OUTSIDE_BOARD, listOf(item), Place(item.place), layers.first())
    }

    private fun checkIsNotAcross(item: PlacedItem, desk: Desk) {
        val shape = item.shape(item.layers.first()) as? CompoundShape ?: return
        val outline = checkNotNull(desk.scope.outline)
        if (shape.parts.isEmpty() || shape.parts.count { outline.contains(it.center) } in listOf(0, shape.parts.size)) return
        val center = item.box.center
        val at = outline.area.polygons.map { it.outline.nearestPoint(center) }.minBy { (it - center).squaredLength }
        var edge: DrawnItem? = null
        var isNearAny = false
        desk.scope.view.forEach(Layer.EDGE_CUTS, item.box) { near ->
            val line = (near as? DrawnItem)?.edgeShape()
            if (line != null && shape.collides(line)) isNearAny = true
        }
        if (isNearAny) return
        desk.scope.view.forEach(Layer.EDGE_CUTS, Box.ofCorners(at, at).inflated(Desk.EPSILON)) { near ->
            val line = (near as? DrawnItem)?.edgeShape()
            val isFirst = line != null && line.collides(at, Desk.EPSILON) && edge.let { it == null || near.item.id < it.item.id }
            if (isFirst) edge = near
        }
        val nearest = edge ?: return
        val verdict = desk.verdict(ConstraintKind.SILK_CLEARANCE, nearest, item)
        if (verdict.isIgnored || verdict.floor < 0) return
        val detail = if (verdict.floor > 0) verdict.broken("clearance", verdict.floor, 0) else ""
        val place = Place(at, Violation.Span(at, at))
        desk.report(BoardCheck.SILK_EDGE_CLEARANCE, listOf(nearest, item), place, item.layers.first(), detail, verdict.rule)
    }
}
