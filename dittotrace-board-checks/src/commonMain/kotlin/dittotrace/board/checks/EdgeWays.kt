package dittotrace.board.checks

import dittotrace.board.CURVE_ERROR
import dittotrace.board.Pad
import dittotrace.board.TrackSegment
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.BoardView
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.drawing.Figure
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Circle
import dittotrace.geometry.Contact
import dittotrace.geometry.IntList
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.collides
import dittotrace.geometry.cos
import dittotrace.geometry.normalized
import dittotrace.geometry.resized
import dittotrace.geometry.rounded
import dittotrace.geometry.sin
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toList
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.model.Layer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/** A part of the edge of a board that a way can bend at: a corner, where [radius] is 0, or the rounding of an [arc] or a circle. */
internal class Bend(val center: Point, val radius: Double, val arc: Arc? = null) {
    val isCorner: Boolean get() = radius == 0.0
    val box: Box get() = arc?.box ?: Box.ofCenter(center, 2 * radius.toLong(), 2 * radius.toLong())
    val ends: List<Point> get() = if (arc == null) emptyList() else listOf(arc.start, arc.end)

    fun covers(p: RealPoint): Boolean = arc == null || arc.coversDirection(p.rounded())

    /** How far it is along the edge from one of its points to another. */
    fun walk(from: Point, to: Point): Double {
        if (from == to) return 0.0
        if (arc == null) return 2 * radius * asin(min(1.0, (from.toReal() - to.toReal()).length / (2 * radius)))
        return radius * abs(turn(from) - turn(to)) * RADIANS
    }

    /** How far [p] is from the start of the arc, in degrees. It can be a little before the start, or behind the end. */
    private fun turn(p: Point): Double {
        val arc = checkNotNull(arc)
        val turned = (Angle.between(center, p) - arc.startAngle).normalized().degrees
        val signed = if (arc.sweep.degrees < 0) FULL - turned else turned
        return if (signed > (abs(arc.sweep.degrees) + FULL) / 2) signed - FULL else signed
    }

    /** Places on the way along the edge from [from] to [to]. */
    fun placesBetween(from: Point, to: Point): List<Point> {
        val start = Angle.between(center, from).degrees
        val way = if (arc == null) {
            (Angle.between(center, to).degrees - start).let { it - FULL * floor(it / FULL + HALF) }
        } else {
            (turn(to) - turn(from)) * (if (arc.sweep.degrees < 0) -1 else 1)
        }
        return (1 until PLACES).map { i ->
            val angle = Angle(start + way * i / PLACES)
            (center.toReal() + RealPoint(angle.cos(), angle.sin()) * radius).rounded()
        }
    }

    private companion object {
        const val FULL = 360.0
        const val HALF = 0.5
        const val RADIANS = PI / 180
        const val PLACES = 8
    }
}

/** A straight way. */
internal class Leg(val from: Point, val to: Point, val length: Double)

/** The straight ways that touch both circles about [a] and [b], from the first to the second. A circle can be a mere point. */
internal fun tangents(a: Point, firstRadius: Double, b: Point, secondRadius: Double): List<Pair<RealPoint, RealPoint>> {
    val way = b.toReal() - a.toReal()
    val distance = way.length
    if (distance == 0.0) return emptyList()
    val along = way / distance
    val across = along.perpendicular
    val sides = if (secondRadius == 0.0) listOf(1.0) else listOf(1.0, -1.0)
    return sides.flatMap { side ->
        val cosine = (firstRadius - side * secondRadius) / distance
        if (abs(cosine) > 1) return@flatMap emptyList()
        val sine = sqrt(1 - cosine * cosine)
        listOf(sine, -sine).map { turn ->
            val normal = along * cosine + across * turn
            (a.toReal() + normal * firstRadius) to (b.toReal() + normal * (side * secondRadius))
        }
    }
}

/**
 * The edge of a board as something that ways over its surface go around. A way is a line of straight parts between copper and
 * bends of the edge, and of parts along the roundings of the edge.
 */
internal class EdgeWays(scope: CheckScope, private val longest: Double) {
    private val error = scope.settings.maxError
    private val groove = scope.settings.least.groove
    private val outline: AreaIndex? =
        BoardOutline.of(scope.board, withHoles = true).takeIf { it.isWhole && it.area.polygons.isNotEmpty() }?.let { AreaIndex(it.area) }
    private val walls = ArrayList<Segment>()
    val bends = ArrayList<Bend>()
    private val wallTree: BoxTree
    private val bendTree: BoxTree

    /** The points where ways bend, and for each the ways to others. */
    val spots = ArrayList<Point>()
    private val numbers = HashMap<Point, Int>()
    private val next = ArrayList<ArrayList<Pair<Int, Double>>>()
    val spotsOn: List<IntList>

    init {
        scope.view.forEach { item ->
            if (item is DrawnItem && Layer.EDGE_CUTS in item.layers) (item.form as? GraphicForm)?.graphic?.figure?.let(::addEdge)
            if (item is PadItem && item.item.kind == Pad.Kind.HOLE) item.hole?.let(::addHole)
        }
        val corners = walls.flatMapTo(LinkedHashSet()) { listOf(it.a, it.b) }
        corners.mapTo(bends) { Bend(it, 0.0) }
        wallTree = BoxTree.of(walls.map { Box.ofCorners(it.a, it.b) })
        bendTree = BoxTree.of(bends.map { it.box })
        spotsOn = bends.map { IntList() }
        connect()
    }

    private fun addWall(a: Point, b: Point) {
        if (a != b) walls += Segment(a, b)
    }

    private fun addWalls(line: Polyline) {
        for (i in 0 until line.segmentCount) line.segment(i).let { addWall(it.a, it.b) }
    }

    private fun addArc(arc: Arc) {
        bends += Bend(arc.center, arc.radius, arc)
    }

    private fun addEdge(figure: Figure) {
        when (figure) {
            is Figure.Segment -> addWall(figure.start, figure.end)
            is Figure.Circle -> bends += Bend(figure.center, figure.radius.toDouble())
            is Figure.Arc -> addArc(Arc(figure.start, figure.mid, figure.end, 0))
            is Figure.Rectangle -> if (figure.cornerRadius >
                0
            ) {
                addRounded(figure.box, figure.cornerRadius)
            } else {
                addWalls(figure.toPolyline(CURVE_ERROR))
            }
            is Figure.Polygon -> addWalls(Polyline(figure.line.points.toList(), closed = true))
            else -> addWalls(figure.toPolyline(error))
        }
    }

    private fun addRounded(box: Box, radius: Int) {
        val inner = box.inflated(-radius)
        for ((x, outerX) in listOf(inner.left to box.left, inner.right to box.right)) {
            addWall(Point(outerX, inner.top), Point(outerX, inner.bottom))
            for ((y, outerY) in listOf(inner.top to box.top, inner.bottom to box.bottom)) {
                val center = Point(x, y)
                val mid = center + Point(outerX - x, outerY - y).resized(radius)
                addArc(Arc(Point(outerX, y), mid, Point(x, outerY), 0))
            }
        }
        for (y in intArrayOf(box.top, box.bottom)) addWall(Point(inner.left, y), Point(inner.right, y))
    }

    private fun addHole(hole: ThickSegment) {
        val radius = hole.width / 2
        val (a, b) = hole.segment
        if (a == b) {
            bends += Bend(a, radius.toDouble())
            return
        }
        val along = (b - a).resized(radius)
        val across = (b - a).perpendicular.resized(radius)
        addWall(a + across, b + across)
        addWall(a - across, b - across)
        addArc(Arc(a + across, a - along, a - across, 0))
        addArc(Arc(b - across, b + along, b + across, 0))
    }

    private fun spot(at: Point): Int = numbers.getOrPut(at) {
        spots += at
        next += ArrayList<Pair<Int, Double>>()
        spots.lastIndex
    }

    private fun join(a: Int, b: Int, length: Double) {
        next[a] += b to length
        next[b] += a to length
    }

    private fun connect() {
        bends.forEachIndexed { i, bend ->
            val own = if (bend.isCorner) listOf(bend.center) else bend.ends
            own.forEach { spotsOn[i].addOnce(spot(it)) }
        }
        for (i in bends.indices) {
            bendTree.forEach(bends[i].box.inflated(longest.toInt())) { j ->
                if (j > i) {
                    for (leg in legs(bends[i], bends[j])) {
                        if (leg.length > longest || !isFree(leg)) continue
                        val from = spot(leg.from)
                        val to = spot(leg.to)
                        join(from, to, leg.length)
                        spotsOn[i].addOnce(from)
                        spotsOn[j].addOnce(to)
                    }
                }
            }
        }
        for ((i, bend) in bends.withIndex()) {
            if (bend.isCorner) continue
            val on = spotsOn[i].toIntArray()
            for (a in on.indices) for (b in a + 1 until on.size) walk(bend, spots[on[a]], spots[on[b]])?.let { join(on[a], on[b], it) }
        }
    }

    private fun IntList.addOnce(value: Int) {
        if (value !in toIntArray()) add(value)
    }

    private fun legs(a: Bend, b: Bend): List<Leg> {
        val legs = ArrayList<Leg>()
        fun add(from: Bend, to: Bend) {
            for ((p, q) in tangents(from.center, from.radius, to.center, to.radius)) {
                if (from.covers(p) && to.covers(q)) legs += Leg(p.rounded(), q.rounded(), (q - p).length)
            }
        }
        add(a, b)
        val ends = b.ends.map { Bend(it, 0.0) }
        for (end in a.ends) Bend(end, 0.0).let { corner -> (ends + b).forEach { add(corner, it) } }
        for (end in ends) add(a, end)
        return legs
    }

    /** How long the way along [bend] is, or null where it is too long or leaves the board. */
    fun walk(bend: Bend, from: Point, to: Point): Double? {
        val length = bend.walk(from, to)
        val isOpen = length <= longest &&
            (from == to || bend.placesBetween(from, to).all { isOnBoard(it, error + EDGE_TOLERANCE) })
        return if (isOpen) length else null
    }

    private fun isOnBoard(p: Point, tolerance: Int): Boolean =
        outline == null || outline.contains(p) || outline.collides(ThickSegment(p, p, 0), tolerance, Contact())

    /** Whether the straight way [leg] stays on the board, and clear of the tracks on [layer] of [view] that are not [own]. */
    fun isFree(leg: Leg, view: BoardView? = null, layer: Layer = Layer.EDGE_CUTS, own: (PlacedItem) -> Boolean = { false }): Boolean {
        if (outline == null) return true
        val way = Segment(leg.from, leg.to)
        val box = Box.ofCorners(way.a, way.b)
        var isFree = if (groove > 0) way.jumpsOnlyGrooves(box) else way.isClear(box)
        if (view == null || !isFree) return isFree
        view.forEach(layer, box) { item ->
            if (isFree && item is TrackItem && item.item is TrackSegment) {
                val track = Segment(item.item.start, item.item.end)
                val reach = (item.item.width / 2 - TOLERANCE).toLong()
                val isUnder =
                    reach > 0 && !own(item) &&
                        (track.squaredDistanceTo(way.a) < reach * reach || track.squaredDistanceTo(way.b) < reach * reach)
                if (isUnder || way.crosses(track)) isFree = false
            }
        }
        return isFree
    }

    private fun Segment.isClear(box: Box): Boolean {
        var isClear = isOnBoard(center, TOLERANCE)
        if (isClear) wallTree.forEach(box) { if (isClear && hits(walls[it])) isClear = false }
        if (isClear) bendTree.forEach(box) { if (isClear && !bends[it].isCorner && crossings(bends[it]).any()) isClear = false }
        return isClear
    }

    /** Whether the way leaves the board only over openings that are too narrow to count. */
    private fun Segment.jumpsOnlyGrooves(box: Box): Boolean {
        val crossings = ArrayList<Point>()
        wallTree.forEach(box) { if (hits(walls[it])) crossing(walls[it])?.let(crossings::add) }
        bendTree.forEach(box) { if (!bends[it].isCorner) crossings += crossings(bends[it]) }
        if (crossings.isEmpty()) return isOnBoard(center, TOLERANCE)
        crossings.sortBy { (it - a).squaredLength }
        return crossings.size % 2 == 0 && crossings.chunked(2).all { (from, to) -> from.squaredDistanceTo(to) <= groove.toLong() * groove }
    }

    private fun Segment.hits(wall: Segment): Boolean = a != wall.a && a != wall.b && b != wall.a && b != wall.b && crosses(wall)

    /** Where the way goes through a rounding, and not just along it. */
    private fun Segment.crossings(bend: Bend): Sequence<Point> {
        val circle = Circle(bend.center, bend.radius.rounded())
        return circle.crossings(this).toList().asSequence().filter { p ->
            (bend.arc == null || bend.arc.coversDirection(p)) && !isTouching(p, a, bend) && !isTouching(p, b, bend)
        }
    }

    /** Whether the way ends at [end] on the rounding and only seems to cross it at [p], as its end is no exact place. */
    private fun Segment.isTouching(p: Point, end: Point, bend: Bend): Boolean {
        if ((p - end).squaredLength <= NEAR_END * NEAR_END) return true
        val isOnRounding = abs((end.toReal() - bend.center.toReal()).length - bend.radius) <= 2
        return isOnRounding && squaredDistanceTo(bend.center) >= (bend.radius - NEAR_END).let { it * it }
    }

    fun forEachBend(box: Box, action: (Int) -> Unit) = bendTree.forEach(box, action)

    /** For each spot how far it is from where a way starts, with the spot before it. */
    class Reached(val distances: DoubleArray, val before: IntArray)

    /** The shortest ways to all spots, from those with a distance in [starts]. */
    fun reach(starts: Map<Int, Double>): Reached {
        val distances = DoubleArray(spots.size) { Double.MAX_VALUE }
        val before = IntArray(spots.size) { START }
        val open = SpotQueue()
        for ((spot, distance) in starts) {
            distances[spot] = distance
            open.add(spot, distance)
        }
        while (true) {
            val (spot, distance) = open.poll() ?: break
            if (distance > distances[spot]) continue
            for ((other, length) in next[spot]) {
                val whole = distance + length
                if (whole <= longest && whole < distances[other]) {
                    distances[other] = whole
                    before[other] = spot
                    open.add(other, whole)
                }
            }
        }
        return Reached(distances, before)
    }

    companion object {
        const val START = -1

        /** How far a way may be off the board, as arcs are not exact there. */
        private const val TOLERANCE = 100
        private const val EDGE_TOLERANCE = 1_000

        /** Nearer to its ends than this a way does not count as crossing the edge. */
        private const val NEAR_END = 50L
    }
}

/** Spots by distance, the nearest first. */
private class SpotQueue {
    private val spots = IntList()
    private val distances = ArrayList<Double>()

    fun add(spot: Int, distance: Double) {
        spots.add(spot)
        distances += distance
        var i = distances.lastIndex
        while (i > 0 && isBefore(i, (i - 1) / 2)) {
            swap(i, (i - 1) / 2)
            i = (i - 1) / 2
        }
    }

    fun poll(): Pair<Int, Double>? {
        if (distances.isEmpty()) return null
        val first = spots[0] to distances[0]
        swap(0, distances.lastIndex)
        spots.removeLast()
        distances.removeLast()
        var i = 0
        while (true) {
            var least = i
            for (child in 2 * i + 1..2 * i + 2) if (child < distances.size && isBefore(child, least)) least = child
            if (least == i) return first
            swap(i, least)
            i = least
        }
    }

    private fun isBefore(a: Int, b: Int) = distances[a] < distances[b] || (distances[a] == distances[b] && spots[a] < spots[b])

    private fun swap(a: Int, b: Int) {
        val spot = spots[a]
        spots[a] = spots[b]
        spots[b] = spot
        val distance = distances[a]
        distances[a] = distances[b]
        distances[b] = distance
    }
}
