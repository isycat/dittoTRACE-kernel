package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.normalized
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.sin
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.math.ceil

/** One end of something that is drawn or measured, and the place [target] that it is at. */
data class EndBinding(val end: Constraint.Anchor, val target: Constraint.Member)

/** The places and outlines on a [board] that constraints can hold: those on [visible] layers, and only on [layer] if one is given. */
class ConstraintPlaces(val board: Board, visible: LayerSet? = null, private val layer: Layer? = null) {
    private class Place(val item: BoardItem, val anchors: List<AnchorPoint>)

    private val places = ArrayList<Place>()

    init {
        val shown = ArrayList<BoardItem>()
        fun add(item: BoardItem) {
            val isShown = visible == null || item.layers.intersects(visible)
            val isOnLayer = layer == null || layer in item.layers
            if (item.isConstrainable && isShown && isOnLayer) shown += item
        }
        board.items.forEach { _, item -> if (item !is Footprint) add(item) }
        board.items.forEach { _, item ->
            if (item is Footprint) {
                item.placed.drawings.forEach(::add)
                item.pads.forEachIndexed { i, pad -> add(pad.copy(at = item.placed.pads[i].at)) }
            }
        }
        shown.mapTo(places) { Place(it, it.anchorPoints()) }
    }

    private val byId = places.associate { it.item.id to it.item }

    private val byAnchors: BoxTree by lazy {
        val held = places.indices.filter { places[it].anchors.isNotEmpty() }
        BoxTree.of(held.map { i -> boxOf(places[i].anchors.map { it.at }) }, held.toIntArray())
    }

    private val byOutline: BoxTree by lazy {
        val lines = places.indices.filter { outlineBox(it) != null }
        BoxTree.of(lines.map { outlineBox(it)!! }, lines.toIntArray())
    }

    fun shape(id: Uuid): BoardShape? = byId[id] as? BoardShape

    /** All of a circle even where only an arc of it is there. */
    private fun outlineBox(place: Int): Box? {
        fun around(center: Point, radius: Int) = Box.ofCorners(center, center).inflated(radius)
        return when (val figure = (places[place].item as? BoardShape)?.figure) {
            is Figure.Segment -> Box.ofCorners(figure.start, figure.end)
            is Figure.Circle -> around(figure.center, figure.radius)
            is Figure.Arc -> around(figure.center, figure.radius)
            is Figure.Ellipse -> around(figure.center, figure.majorRadius)
            else -> null
        }
    }

    /** The places in [tree] near [at], as they are in the list. */
    private fun near(tree: BoxTree, at: Point, distance: Double): List<Place> {
        val reach = ceil(distance).toInt()
        val found = ArrayList<Int>()
        tree.forEach(Box.ofCorners(at, at).inflated(reach)) { found += it }
        return found.sorted().map { places[it] }
    }

    private fun boxOf(points: List<Point>) = Box(
        points.minOf { it.x },
        points.minOf { it.y },
        points.maxOf { it.x },
        points.maxOf { it.y },
    )

    private fun distance(a: Point, b: Point) = (a - b).toReal().length

    /** The place nearest to [at] and no farther than [distance] from it, but for those in [except]. */
    fun nearestAnchor(at: Point, distance: Double, except: Collection<Constraint.Member> = emptyList()): Constraint.Member? {
        var least = distance
        var nearest: Constraint.Member? = null
        for (place in near(byAnchors, at, distance)) {
            for (anchor in place.anchors) {
                val away = distance(anchor.at, at)
                if (away > least) continue
                val member = anchor.of(place.item)
                if (member in except) continue
                least = away
                nearest = member
            }
        }
        return nearest
    }

    /** The line, or [withCurves] the circle or ellipse, that passes nearest to [at] and no farther than [distance] from it. */
    fun nearestOutline(at: Point, distance: Double, withCurves: Boolean): BoardShape? {
        var least = distance
        var nearest: BoardShape? = null
        for (place in near(byOutline, at, distance)) {
            val shape = place.item as BoardShape
            val away = shape.figure.distanceTo(at, withCurves) ?: continue
            if (away > least) continue
            least = away
            nearest = shape
        }
        return nearest
    }

    private fun Figure.distanceTo(at: Point, withCurves: Boolean): Double? = when {
        this is Figure.Segment -> Segment(start, end).distanceTo(at).toDouble()
        !withCurves -> null
        this is Figure.Ellipse -> distanceAlongRay(at)
        this is Figure.Circle -> abs(distance(at, center) - radius)
        this is Figure.Arc -> abs(distance(at, center) - radius)
        else -> null
    }

    /** How far [at] is from the ellipse on the straight line through its centre. */
    private fun Figure.Ellipse.distanceAlongRay(at: Point): Double? {
        if (majorRadius <= 0 || minorRadius <= 0) return null
        val (x, y) = (at - center).toReal()
        val direction = atan2(y, x) - rotation.radians
        val radius = majorRadius.toDouble() * minorRadius / hypot(minorRadius * cos(direction), majorRadius * sin(direction))
        return abs(hypot(x, y) - radius)
    }

    /**
     * What the ends [start] and [end] of the item [id] are at, no farther than [distance]: two places on one other item if there are
     * such, else each the nearest place.
     */
    fun bindings(id: Uuid, start: Point, end: Point?, distance: Double): List<EndBinding> {
        val pair = end?.let { bestPair(id, start, it, distance) }
        if (pair != null) return listOf(EndBinding(Constraint.Anchor.START, pair.first), EndBinding(Constraint.Anchor.END, pair.second))
        val except = mutableListOf(Constraint.Member(id, Constraint.Anchor.START), Constraint.Member(id, Constraint.Anchor.END))
        return listOf(Constraint.Anchor.START to start, Constraint.Anchor.END to end).mapNotNull { (anchor, at) ->
            at?.let { nearestAnchor(it, distance, except) }?.let { target ->
                except += target
                EndBinding(anchor, target)
            }
        }
    }

    private fun bestPair(id: Uuid, start: Point, end: Point, distance: Double): Pair<Constraint.Member, Constraint.Member>? {
        var least = Double.POSITIVE_INFINITY
        var best: Pair<Constraint.Member, Constraint.Member>? = null
        for (place in near(byAnchors, start, distance).filter { it.item.id != id }) {
            val anchors = place.anchors
            val toEnd = anchors.map { distance(it.at, end) }
            val atEnd = anchors.indices.filter { toEnd[it] <= distance }.sortedBy { toEnd[it] }.take(2)
            for (i in anchors.indices) {
                val toStart = distance(anchors[i].at, start)
                val j = atEnd.firstOrNull { it != i }
                if (j == null || toStart > distance || toStart + toEnd[j] >= least) continue
                least = toStart + toEnd[j]
                best = anchors[i].of(place.item) to anchors[j].of(place.item)
            }
        }
        return best
    }

    /** Calls [action] for each place on a shape that is no farther than [distance] from [line]. */
    internal fun forEachBeside(line: Segment, distance: Double, action: (Constraint.Member, Point) -> Unit) {
        val found = ArrayList<Int>()
        byAnchors.forEach(Box.ofCorners(line.a, line.b).inflated(ceil(distance).toInt())) { found += it }
        for (place in found.sorted().map { places[it] }) {
            if (place.item !is BoardShape) continue
            for (anchor in place.anchors) if (line.distanceTo(anchor.at) <= distance) action(anchor.of(place.item), anchor.at)
        }
    }

    /** The circle or arc that a radius from [center] to [rim] measures, each no farther than [distance] from where it should be. */
    fun measuredByRadius(center: Point, rim: Point, distance: Double): BoardShape? {
        var least = Double.POSITIVE_INFINITY
        var best: BoardShape? = null
        for (place in near(byAnchors, center, distance)) {
            val shape = place.item as? BoardShape
            val radius = shape?.figure?.roundRadius ?: continue
            val middle = place.anchors.last().at
            val fromCenter = distance(middle, center)
            val fromRim = abs(distance(rim, middle) - radius)
            val isNear = fromCenter <= distance && fromRim <= distance && fromCenter + fromRim < least
            if (isNear && (shape.figure as? Figure.Arc)?.isBeside(rim, distance) != false) {
                least = fromCenter + fromRim
                best = shape
            }
        }
        return best
    }

    /** Whether a point near the circle of this arc is at the arc itself. */
    private fun Figure.Arc.isBeside(at: Point, distance: Double): Boolean {
        if (distance(at, start) <= distance || distance(at, end) <= distance) return true
        return (Angle.between(center, at) - startAngle).normalized().degrees <= sweep.degrees
    }
}
