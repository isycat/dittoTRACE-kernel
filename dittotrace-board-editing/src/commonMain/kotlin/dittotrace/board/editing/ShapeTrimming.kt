package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.drawing.Figure
import dittotrace.drawing.curve
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.Curve
import dittotrace.geometry.CurveContact
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.Segment
import dittotrace.geometry.corners
import dittotrace.geometry.distanceTo
import dittotrace.geometry.meetings
import dittotrace.geometry.normalized
import dittotrace.geometry.parameterOf
import dittotrace.geometry.rotated
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.random.Random

/** What becomes of a shape that is cut off or drawn out where it meets others. */
sealed interface ShapeChange {
    /**
     * The shape becomes the [figures], none where nothing is left of it. [removed] is what goes away, and [boundaries] are the
     * shapes that it ends at now.
     */
    data class Done(val figures: List<Figure>, val removed: Figure?, val boundaries: List<BoardShape>) : ShapeChange

    data class Refused(val fault: Fault) : ShapeChange

    enum class Fault { NOT_EDITABLE, LOCKED, NOTHING_MET, UNCLEAR, DEGENERATE }
}

/** This board with [change] made to the shape [handle]. Pieces after the first are new items. */
fun Board.withShapeChanged(handle: Int, change: ShapeChange.Done, random: Random = Random.Default): Board = edited {
    val shape = get(handle) as BoardShape
    if (change.figures.isEmpty()) remove(handle)
    change.figures.forEachIndexed { i, figure ->
        val piece = shape.copy(graphic = shape.graphic.copy(figure = figure))
        if (i == 0) set(handle, piece) else add(piece.copy(id = Uuid.random(random)))
    }
}

/** This shape without the part at [at], up to the nearest places on either side where one of [boundaries] on its layer meets it. */
fun BoardShape.trimmed(at: Point, boundaries: List<BoardShape>): ShapeChange {
    val way = way(at)
    val fault = when {
        figure.curve() == null || figure is Figure.Ellipse -> ShapeChange.Fault.NOT_EDITABLE
        isLocked -> ShapeChange.Fault.LOCKED
        way == null -> ShapeChange.Fault.DEGENERATE
        else -> null
    }
    return if (way == null || fault != null) ShapeChange.Refused(checkNotNull(fault)) else trimmed(way, at, boundaries)
}

private fun BoardShape.trimmed(way: Way, at: Point, boundaries: List<BoardShape>): ShapeChange {
    val cuts = ArrayList<Cut>()
    var isMet = false
    var isAlong = false
    forEachMeeting(way.curve, boundaries, { isAlong = true }) { boundary, p ->
        isMet = true
        val position = way.positionOf(p)
        val isInside = way.isClosed || (position > NEAR_END && position < 1.0 - NEAR_END)
        if (isInside && cuts.none { isSamePlace(it.at, p) }) cuts += Cut(position, p, boundary)
    }
    val pointed = way.pointedAt(at)
    val fault = when {
        !isMet && isAlong -> ShapeChange.Fault.UNCLEAR
        !isMet || (way.isClosed && cuts.size < 2) -> ShapeChange.Fault.NOTHING_MET
        cuts.any { abs(it.position - pointed) <= NEAR_END } -> ShapeChange.Fault.UNCLEAR
        else -> null
    }
    return if (fault != null) ShapeChange.Refused(fault) else way.cutAt(pointed, cuts.sortedBy { it.position })
}

/** What is left without the piece that is [pointed] at, between the [cuts] on its two sides. */
private fun Way.cutAt(pointed: Double, cuts: List<Cut>): ShapeChange {
    val before = cuts.lastOrNull { it.position < pointed } ?: cuts.lastOrNull().takeIf { isClosed }
    val after = cuts.firstOrNull { it.position > pointed } ?: cuts.firstOrNull().takeIf { isClosed }
    val left = if (isClosed) {
        listOf(between(after!!.at, before!!.at))
    } else {
        listOfNotNull(before?.let { between(start, it.at) }, after?.let { between(it.at, end) })
    }
    return ShapeChange.Done(
        left + others.map { Figure.Segment(it.a, it.b) },
        between(before?.at ?: start, after?.at ?: end),
        listOfNotNull(before?.boundary, after?.boundary).distinct(),
    )
}

/** This line or arc drawn out from its end, or [fromStart] from its start, to the next of [boundaries]. An arc that meets none closes. */
fun BoardShape.extended(fromStart: Boolean, boundaries: List<BoardShape>): ShapeChange {
    val figure = figure
    val reach = reach(fromStart)
    val fault = when {
        figure !is Figure.Segment && figure !is Figure.Arc -> ShapeChange.Fault.NOT_EDITABLE
        isLocked -> ShapeChange.Fault.LOCKED
        reach == null -> ShapeChange.Fault.DEGENERATE
        else -> null
    }
    if (reach == null || fault != null) return ShapeChange.Refused(checkNotNull(fault))
    var nearest: Cut? = null
    forEachMeeting(reach.curve, boundaries, {}) { boundary, p ->
        val distance = if (isSamePlace(p, reach.from)) null else reach.distanceTo(p)
        if (distance != null && distance < (nearest?.position ?: Double.POSITIVE_INFINITY)) nearest = Cut(distance, p, boundary)
    }
    val found = nearest ?: return when (reach) {
        is Reach.Straight -> ShapeChange.Refused(ShapeChange.Fault.NOTHING_MET)
        is Reach.Round -> ShapeChange.Done(listOf(Figure.Circle(reach.circle.center, reach.circle.radius)), null, emptyList())
    }
    return ShapeChange.Done(listOf(reach.figureTo(found.at)), null, listOf(found.boundary))
}

/** Whether [p] is nearer to the start of this line or arc than to its end. */
fun BoardShape.isNearerToStart(p: Point): Boolean {
    val (start, end) = ends() ?: return false
    return start.distanceTo(p) < end.distanceTo(p)
}

/** The part of [world] that this shape can be drawn out to; null where it can not be at all. */
fun BoardShape.extensionBox(fromStart: Boolean, world: Box): Box? = when (val reach = reach(fromStart)) {
    null -> null
    is Reach.Round -> reach.circle.run { Box(center.x, center.y, center.x, center.y).inflated(radius) }.common(world)
    is Reach.Straight -> reach.ray.clipped(world)?.let { inside ->
        Box.ofCorners(reach.from, listOf(inside.a, inside.b).maxBy { it.distanceTo(reach.ray.start) })
    }
}

private fun Box.common(other: Box): Box? =
    Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
        .takeIf { it.left <= it.right && it.top <= it.bottom }

/** Where a shape is met. */
private class Cut(val position: Double, val at: Point, val boundary: BoardShape)

private inline fun BoardShape.forEachMeeting(
    curve: Curve,
    boundaries: List<BoardShape>,
    onOverlap: () -> Unit,
    action: (BoardShape, Point) -> Unit,
) {
    for (boundary in boundaries) {
        if (boundary.id == id || boundary.layer != layer) continue
        val other = boundary.figure.curve() ?: continue
        val contact = CurveContact()
        val meetings = curve.meetings(other, contact)
        if (contact.isOverlapping) onOverlap() else meetings.forEach { action(boundary, it) }
    }
}

private fun BoardShape.ends(): Pair<Point, Point>? = when (val figure = figure) {
    is Figure.Segment -> figure.start to figure.end
    is Figure.Arc -> figure.start to figure.end
    else -> null
}

/** The part of a shape that is cut, as a way from 0 to 1. */
private sealed class Way(val curve: Curve) {
    open val isClosed: Boolean get() = false
    abstract val start: Point
    abstract val end: Point

    /** The sides of a rectangle that are not cut. */
    open val others: List<Segment> get() = emptyList()

    abstract fun positionOf(p: Point): Double

    abstract fun pointedAt(p: Point): Double

    abstract fun between(from: Point, to: Point): Figure

    class Straight(private val segment: Segment, override val others: List<Segment> = emptyList()) : Way(segment) {
        override val start: Point get() = segment.a
        override val end: Point get() = segment.b

        override fun positionOf(p: Point): Double = segment.parameterOf(p)

        override fun pointedAt(p: Point): Double = positionOf(p).coerceIn(0.0, 1.0)

        override fun between(from: Point, to: Point): Figure = Figure.Segment(from, to)
    }

    class Round(private val arc: Arc) : Way(arc) {
        override val start: Point get() = arc.start
        override val end: Point get() = arc.end

        override fun positionOf(p: Point): Double = when {
            isSamePlace(p, start) -> 0.0
            isSamePlace(p, end) -> 1.0
            else -> abs(Arc.ofCenter(start, p, arc.center, arc.isClockwise).sweep.degrees / arc.sweep.degrees)
        }

        override fun pointedAt(p: Point): Double = positionOf(arc.nearestPoint(p))

        override fun between(from: Point, to: Point): Figure = Arc.ofCenter(from, to, arc.center, arc.isClockwise).figure()
    }

    class Closed(private val circle: Circle) : Way(circle) {
        override val isClosed: Boolean get() = true
        override val start: Point get() = Point(circle.center.x + circle.radius, circle.center.y)
        override val end: Point get() = start

        /** The angle grows the way that arcs do. */
        override fun positionOf(p: Point): Double = Angle.between(circle.center, p).normalized().degrees / FULL_TURN

        override fun pointedAt(p: Point): Double = positionOf(p)

        override fun between(from: Point, to: Point): Figure = Figure.Arc.about(circle.center, from, to)
    }
}

private fun BoardShape.way(at: Point): Way? = when (val figure = figure) {
    is Figure.Segment -> Segment(figure.start, figure.end).takeUnless { it.isPoint }?.let { Way.Straight(it) }
    is Figure.Rectangle -> {
        val corners = figure.box.corners()
        val sides = (0 until 4).map { Segment(corners[it], corners[(it + 1) % 4]) }
        val nearest = sides.minBy { it.squaredDistanceTo(at) }
        if (sides.any { it.isPoint }) null else Way.Straight(nearest, sides - nearest)
    }
    is Figure.Arc -> Arc(figure.start, figure.mid, figure.end, 0).takeIf { it.isUsable }?.let { Way.Round(it) }
    is Figure.Circle -> Circle(figure.center, figure.radius).takeIf { it.radius in 1..MOST_RADIUS }?.let { Way.Closed(it) }
    else -> null
}

/** Where a shape goes to when it is drawn out from the end [from]. */
private sealed class Reach(val curve: Curve, val from: Point) {
    /** How far on [p] is, or null where the shape does not get there. */
    abstract fun distanceTo(p: Point): Double?

    abstract fun figureTo(p: Point): Figure

    class Straight(val ray: Ray, private val isStart: Boolean) : Reach(ray, ray.through) {
        override fun distanceTo(p: Point): Double? = if (ray.start.distanceTo(p) <= ray.start.distanceTo(from)) null else from.distanceTo(p)

        override fun figureTo(p: Point): Figure = if (isStart) Figure.Segment(p, ray.start) else Figure.Segment(ray.start, p)
    }

    class Round(private val arc: Arc, val circle: Circle, private val isStart: Boolean) :
        Reach(circle, if (isStart) arc.start else arc.end) {
        override fun distanceTo(p: Point): Double? {
            val more = if (isStart) arcBetween(p, from) else arcBetween(from, p)
            val degrees = abs(more.sweep.degrees)
            return degrees.takeIf { it > LEAST_ANGLE && abs(arc.sweep.degrees) + it < FULL_TURN - LEAST_ANGLE }
        }

        override fun figureTo(p: Point): Figure = (if (isStart) arcBetween(p, arc.end) else arcBetween(arc.start, p)).figure()

        private fun arcBetween(start: Point, end: Point) = Arc.ofCenter(start, end, arc.center, arc.isClockwise)
    }
}

private fun BoardShape.reach(fromStart: Boolean): Reach? = when (val figure = figure) {
    is Figure.Segment -> {
        val ray = if (fromStart) Ray(figure.end, figure.start) else Ray(figure.start, figure.end)
        if (figure.start == figure.end) null else Reach.Straight(ray, fromStart)
    }
    is Figure.Arc -> Arc(figure.start, figure.mid, figure.end, 0).takeIf { it.isUsable }?.let {
        Reach.Round(it, Circle(it.center, it.radius.toInt()), fromStart)
    }
    else -> null
}

internal fun Arc.figure(): Figure = Figure.Arc.through(start, mid, end)

private val Arc.isUsable: Boolean
    get() = radius > 0 && radius <= MOST_RADIUS && abs(sweep.degrees).let { it >= LEAST_ANGLE && it < FULL_TURN - LEAST_ANGLE }

private fun isSamePlace(a: Point, b: Point): Boolean = (a - b).squaredLength <= 2

private const val NEAR_END = 1e-7
private const val LEAST_ANGLE = 1e-6
private const val FULL_TURN = 360.0
private const val MOST_RADIUS = Int.MAX_VALUE / 2
