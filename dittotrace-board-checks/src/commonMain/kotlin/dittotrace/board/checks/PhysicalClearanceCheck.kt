package dittotrace.board.checks

import dittotrace.board.CURVE_ERROR
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.Verdict
import dittotrace.board.view.CrossForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Angle
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.collides
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.abs

/** Things nearer to each other than rules allow whatever nets and layers they are on, and parts of one thing that are. */
internal object PhysicalClearanceCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.CLEARANCE, BoardCheck.HOLE_CLEARANCE)
    override val kinds = listOf(ConstraintKind.PHYSICAL_CLEARANCE, ConstraintKind.PHYSICAL_HOLE_CLEARANCE)

    private val COURTYARDS = LayerSet.of(Layer.FRONT_COURTYARD) + Layer.BACK_COURTYARD
    private val FRONT = LayerSet.of(
        listOf(Layer.FRONT_SILK, Layer.FRONT_MASK, Layer.FRONT_ADHESIVE, Layer.FRONT_PASTE, Layer.FRONT_COURTYARD),
    )
    private val BACK = LayerSet.of(listOf(Layer.BACK_SILK, Layer.BACK_MASK, Layer.BACK_ADHESIVE, Layer.BACK_PASTE, Layer.BACK_COURTYARD))

    override fun isNeeded(scope: CheckScope): Boolean = reach(scope) > 0 && scope.hasPhysicalLeads

    override fun reach(scope: CheckScope): Int = kinds.maxOf(scope::reach)

    private fun isMeant(item: PlacedItem): Boolean =
        item !is ZoneItem && (item !is DrawnItem || (item.isVisible && item.form !is PictureForm && item.form !is CrossForm))

    /** Whether rules ask for a distance from the item because of what it is itself. Most ask so only for a few items. */
    fun leads(item: PlacedItem, judge: Judge): Boolean = kinds.any { judge.leads(it, item) }

    private fun leads(item: PlacedItem, desk: Desk): Boolean = leads(item, desk.judge)

    /**
     * An item that leads looks for all that is near it, and one that does not leaves it to those that lead. Where only what was
     * changed is looked at, that has to look for itself.
     */
    override fun check(item: PlacedItem, desk: Desk) {
        val isLeading = leads(item, desk)
        if (isLeading) checkInside(item, desk)
        if (!isLeading && !desk.isPartial) return
        if (isMeant(item)) {
            checkNear(item, isLeading, desk)
        } else if (item is ZoneItem) {
            checkZone(item, isLeading, desk)
        }
    }

    private fun checkNear(item: PlacedItem, isLeading: Boolean, desk: Desk) {
        val own = ownLayers(item)
        val all = allLayers(item, desk.scope)
        for (other in near(item, own, all, desk)) {
            val isMine = when {
                leads(other, desk) == isLeading -> isLeading && desk.isMine(other)
                else -> isLeading || desk.isKept(other)
            }
            if (!isMine) continue
            val layers = (own and allLayers(other, desk.scope)) or (all and ownLayers(other))
            val (first, second) = if (item.item.id <= other.item.id) item to other else other to item
            layers.any { check(first, second, it, desk) }
        }
        for (layer in own) {
            desk.scope.view.forEach(layer, item.box.inflated(reach(desk.scope))) { zone ->
                val isMine = zone is ZoneItem && zone.item.rule == null && (isLeading || leads(zone, desk))
                if (isMine) checkZone(item, zone, layer, desk)
            }
        }
    }

    /** Checks what does not look at [zone] itself. */
    private fun checkZone(zone: ZoneItem, isLeading: Boolean, desk: Desk) {
        if (zone.item.rule != null) return
        for (layer in zone.layers) {
            val box = zone.box.inflated(reach(desk.scope))
            fun add(item: PlacedItem) {
                if (!isMeant(item) || layer !in ownLayers(item)) return
                val isMine = if (desk.isPartial) desk.isKept(item) && (isLeading || leads(item, desk)) else !leads(item, desk)
                if (isMine) checkZone(item, zone, layer, desk)
            }
            desk.scope.view.forEach(layer, box, ::add)
            if (layer in COURTYARDS) desk.scope.view.forEachFootprint(layer, box, ::add)
        }
    }

    private fun ownLayers(item: PlacedItem): LayerSet = if (item is FootprintItem) COURTYARDS else item.layers

    /** The layers on which the item is in the way: a hole is on all that it goes through, and the edge of the board on all. */
    private fun allLayers(item: PlacedItem, scope: CheckScope): LayerSet = when {
        item is FootprintItem -> COURTYARDS
        item.hole != null -> {
            val isFront = Layer.FRONT_COPPER in item.layers
            val isBack = Layer.BACK_COPPER in item.layers
            var layers = item.layers
            if (isFront) layers = layers or FRONT
            if (isBack) layers = layers or BACK
            if (isFront && isBack) layers or scope.copper else layers
        }
        Layer.EDGE_CUTS in item.layers -> item.layers or FRONT or BACK or LayerSet.ALL_COPPER
        else -> item.layers
    }

    private fun near(item: PlacedItem, own: LayerSet, all: LayerSet, desk: Desk): Set<PlacedItem> {
        val view = desk.scope.view
        val box = item.box.inflated(reach(desk.scope))
        val found = LinkedHashSet<PlacedItem>()
        fun add(other: PlacedItem) {
            val isOwn = other === item || other.parent === item || item.parent === other
            if (!isOwn && isMeant(other)) found += other
        }
        for (layer in all) view.forEach(layer, box, ::add)
        for (layer in all and COURTYARDS) view.forEachFootprint(layer, box, ::add)
        view.forEachDrilled(box, ::add)
        if (!(own and (FRONT or BACK or LayerSet.ALL_COPPER)).isEmpty()) view.forEach(Layer.EDGE_CUTS, box, ::add)
        return found
    }

    private fun shape(item: PlacedItem, layer: Layer, scope: CheckScope): Shape? = when {
        item is FootprintItem -> {
            val courtyard = if (layer == Layer.FRONT_COURTYARD) item.form.frontCourtyard else item.form.backCourtyard
            courtyard.area.polygons.firstOrNull()?.let { SimplePolygon(it.outline) }
        }
        else -> scope.shape(item, layer)
    }

    /** Whether [a] and [b] are too near to each other on [layer]. */
    private fun check(a: PlacedItem, b: PlacedItem, layer: Layer, desk: Desk): Boolean {
        val shapeA = shape(a, layer, desk.scope) ?: return false
        val shapeB = shape(b, layer, desk.scope) ?: return false
        val pair = listOf(a, b)
        var isFound = false
        fun compare(verdict: Verdict, check: BoardCheck, one: Shape, two: Shape) {
            if (verdict.isIgnored || verdict.floor <= 0 || !one.collides(two, verdict.floor, desk.contact)) return
            val place = desk.between(one, two, desk.contact.distance, desk.contact.at)
            desk.report(check, pair, place, layer, verdict.broken("clearance", verdict.floor, desk.contact.distance), verdict.rule)
            isFound = true
        }
        compare(desk.verdict(ConstraintKind.PHYSICAL_CLEARANCE, a, b, layer), BoardCheck.CLEARANCE, shapeA, shapeB)
        val holeA = a.hole?.let { desk.scope.hole(a, layer) }
        val holeB = b.hole?.let { desk.scope.hole(b, layer) }
        if (holeA == null && holeB == null) return isFound
        val verdict = desk.verdict(ConstraintKind.PHYSICAL_HOLE_CLEARANCE, b, a, layer)
        if (holeA != null) compare(verdict, BoardCheck.HOLE_CLEARANCE, holeA, shapeB)
        if (holeB != null) compare(verdict, BoardCheck.HOLE_CLEARANCE, holeB, shapeA)
        return isFound
    }

    private fun checkZone(item: PlacedItem, zone: ZoneItem, layer: Layer, desk: Desk) {
        val area = (if (layer.isCopper) desk.scope.fill(zone, layer) else AreaIndex(zone.outline)) ?: return
        fun compare(verdict: Verdict, check: BoardCheck, shape: Shape) {
            if (verdict.isIgnored || verdict.floor <= 0 || !area.collides(shape, verdict.floor, desk.contact)) return
            val detail = verdict.broken("clearance", verdict.floor, desk.contact.distance)
            desk.report(check, listOf(item, zone), Place(desk.contact.at), layer, detail, verdict.rule)
        }
        val shape = shape(item, layer, desk.scope) ?: return
        compare(desk.verdict(ConstraintKind.PHYSICAL_CLEARANCE, item, zone, layer), BoardCheck.CLEARANCE, shape)
        val hole = item.hole?.let { desk.scope.hole(item, layer) } ?: return
        compare(desk.verdict(ConstraintKind.PHYSICAL_HOLE_CLEARANCE, item, zone, layer), BoardCheck.HOLE_CLEARANCE, hole)
    }

    // One thing against itself.

    private fun checkInside(item: PlacedItem, desk: Desk) {
        for (layer in item.layers and desk.scope.copper) {
            val inside = Inside(item, layer, desk)
            when (item) {
                is ZoneItem -> if (item.item.rule == null) inside.checkFill(item)
                is DrawnItem -> (item.form as? GraphicForm)?.let { inside.checkGraphic(it.graphic) }
                else -> Unit
            }
        }
    }

    private class Inside(private val item: PlacedItem, private val layer: Layer, private val desk: Desk) {
        private val verdict = desk.verdict(ConstraintKind.PHYSICAL_CLEARANCE, item, null, layer)
        private val clearance = verdict.floor
        private val isNeeded = !verdict.isIgnored && clearance > Desk.EPSILON

        fun checkGraphic(graphic: Graphic) {
            if (!isNeeded) return
            val isLine = graphic.figure is Figure.Polygon || graphic.figure is Figure.Bezier || graphic.figure is Figure.Arc
            if (isLine) checkLine(graphic.figure.toPolyline(CURVE_ERROR), graphic.stroke.width)
        }

        fun checkFill(zone: ZoneItem) {
            if (!isNeeded) return
            val fill = zone.item.fills[layer]?.polygons?.copy()?.also { it.simplify() } ?: return
            for ((i, polygon) in fill.polygons.withIndex()) {
                val outline = SimplePolygon(polygon.outline)
                val near = polygon.outline.box.inflated(clearance)
                for (other in fill.polygons.subList(i + 1, fill.polygons.size)) {
                    if (other.outline.box.intersects(near)) checkApart(outline, near, other.outline)
                }
                for (hole in polygon.holes) checkLine(hole, 0)
            }
        }

        private fun checkApart(outline: SimplePolygon, near: Box, other: Polyline) {
            for (j in 0 until other.segmentCount) {
                val segment = other.segment(j)
                if (!Box.ofCorners(segment.a, segment.b).intersects(near)) continue
                if (!outline.collides(segment, clearance - Desk.EPSILON, desk.contact)) continue
                val detail = verdict.broken("clearance", clearance, desk.contact.distance)
                desk.report(BoardCheck.CLEARANCE, listOf(item), Place(desk.contact.at), layer, detail, verdict.rule)
            }
        }

        /** Finds where a line comes back near itself. What goes on in nearly the same direction is not coming back. */
        private fun checkLine(line: Polyline, width: Int) {
            val count = line.segmentCount
            if (count == 0) return
            val angles = angles(line)
            val limit = clearance + width - Desk.EPSILON
            val found = ArrayList<Near>()
            for (i in 0 until count) {
                val segment = line.segment(i)
                val candidates = candidates(i, count, line.isClosed) { isAlong(angles[i], angles[it]) }
                for (j in candidates) {
                    val other = line.segment(j)
                    val distance = segment.distanceTo(other)
                    if (distance >= limit) continue
                    val at = Segment(segment.nearestPoint(other), other.nearestPoint(segment)).center
                    val last = found.lastOrNull()
                    when {
                        last == null || (at - last.at).length >= clearance * 2 -> found += Near(at, distance)
                        distance < last.distance -> found[found.lastIndex] = Near(at, distance)
                    }
                }
            }
            for (near in found) {
                val message = "Internal clearance violation (${verdict.broken("clearance", clearance, near.distance)})"
                desk.report(BoardCheck.CLEARANCE, listOf(item), Place(near.at), layer, rule = verdict.rule, message = message)
            }
        }

        private inline fun candidates(i: Int, count: Int, isClosed: Boolean, isAlong: (Int) -> Boolean): IntRange {
            var first = i + 1
            while (first < count && isAlong(first)) first++
            var last = count - 1
            if (isClosed) {
                if (i > 0) last = i - 1
                val end = minOf(first, count - 1)
                while (last != end && isAlong(last)) last = if (last == 0) count - 1 else last - 1
            }
            return first..(if (last < i) count - 1 else last)
        }

        private fun isAlong(a: Double, b: Double): Boolean {
            val turn = abs(a - b)
            return (if (turn > HALF_TURN) 2 * HALF_TURN - turn else turn) < STRAIGHT
        }

        /** The directions of the segments in degrees. One that is too short to have any has that of its neighbour. */
        private fun angles(line: Polyline): DoubleArray {
            val angles = DoubleArray(line.segmentCount) { i ->
                val segment = line.segment(i)
                if (segment.length > 2 * Desk.EPSILON) Angle.of(segment.b - segment.a).degrees else Double.NaN
            }
            for (i in 1 until angles.size) if (angles[i].isNaN()) angles[i] = angles[i - 1]
            for (i in angles.size - 2 downTo 0) if (angles[i].isNaN()) angles[i] = angles[i + 1]
            return angles
        }
    }

    private class Near(val at: Point, val distance: Int)

    private const val HALF_TURN = 180.0

    /** Two segments that turn by less than this still go the same way. */
    private const val STRAIGHT = 160.0
}
