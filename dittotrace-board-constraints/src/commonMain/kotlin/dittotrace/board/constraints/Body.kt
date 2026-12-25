package dittotrace.board.constraints

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.Pad
import dittotrace.board.moved
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.normalized180
import dittotrace.geometry.resized
import dittotrace.geometry.toList
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.solver.Apart
import dittotrace.solver.EllipseAt
import dittotrace.solver.LineAt
import dittotrace.solver.OnCircleAt
import dittotrace.solver.OnEllipseAt
import dittotrace.solver.PointAt
import dittotrace.solver.RelationSystem
import dittotrace.solver.addPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** A circle or an arc as numbers of a system. */
internal class CircleAt(val center: PointAt, val radius: Int)

/** The numbers of a [system], which counts in millimetres from [origin] so that all of them are about as large. */
internal class Numbers(val system: RelationSystem, private val origin: Point) {
    fun x(value: Double): Double = (value - origin.x) / UNIT

    fun y(value: Double): Double = (value - origin.y) / UNIT

    fun x(value: Int): Double = x(value.toDouble())

    fun y(value: Int): Double = y(value.toDouble())

    fun length(value: Double): Double = value / UNIT

    fun add(p: Point): PointAt = system.addPoint(x(p.x), y(p.y))

    fun xAt(number: Int): Int = (system[number] * UNIT + origin.x).rounded()

    fun yAt(number: Int): Int = (system[number] * UNIT + origin.y).rounded()

    fun pointAt(at: PointAt): Point = Point(xAt(at.x), yAt(at.y))

    companion object {
        const val UNIT = 1e6
    }
}

internal fun Numbers.addLength(value: Double): Int = system.add(length(value))

internal fun Numbers.lengthAt(number: Int): Double = system[number] * Numbers.UNIT

internal fun Numbers.distance(a: PointAt, b: PointAt): Double = hypot(system[b.x] - system[a.x], system[b.y] - system[a.y])

/** An item as numbers of a system. */
internal sealed class Body(val held: HeldItem) {
    /** The item as the numbers last made it. */
    var item: BoardItem = held.item
        private set

    /** The points that make it up. They move by the same where it moves as a whole. */
    abstract val points: List<PointAt>
    open val radius: Int? get() = null

    /** Those of the [points] that say how it lies. Any others follow from them. */
    open val leading: List<PointAt> get() = points

    open val line: LineAt? get() = null
    open val circle: CircleAt? get() = null
    open val ellipse: EllipseAt? get() = null

    abstract fun anchor(anchor: Constraint.Anchor, index: Int): PointAt?

    /** The points that stay as well as they can while [dragged] is dragged. */
    open fun others(dragged: Constraint.Member): List<PointAt> = emptyList()

    /** Whether the radius stays while [dragged] is dragged. */
    open fun keepsRadius(dragged: Constraint.Member): Boolean = false

    /** The item as the numbers have it now; null where it stays as it is, also because it would shrink to nothing. */
    protected abstract fun changed(numbers: Numbers): BoardItem?

    fun update(numbers: Numbers): BoardItem? = changed(numbers)?.also { item = it }

    protected fun figure(figure: Figure): BoardItem = (item as BoardShape).run { copy(graphic = graphic.copy(figure = figure)) }

    protected fun ends(anchor: Constraint.Anchor, start: PointAt, end: PointAt?): PointAt? = when (anchor) {
        Constraint.Anchor.START -> start
        Constraint.Anchor.END -> end
        else -> null
    }

    companion object {
        /** An item that was longer does not get shorter than this. */
        const val LEAST = 1000

        fun of(held: HeldItem, numbers: Numbers): Body? = when (val item = held.item) {
            is Pad -> PadBody(held, numbers.add(item.at))
            is Dimension -> DimensionBody(held, item, numbers)
            is BoardShape -> when (val figure = item.figure) {
                is Figure.Segment -> SegmentBody(held, numbers.add(figure.start), numbers.add(figure.end))
                is Figure.Bezier -> BezierBody(held, numbers.add(figure.start), numbers.add(figure.end))
                is Figure.Rectangle -> RectangleBody(held, figure, numbers.add(figure.start), numbers.add(figure.end))
                is Figure.Circle -> CircleBody(held, numbers.add(figure.center), numbers.addLength(figure.radius.toDouble()))
                is Figure.Arc -> ArcBody(held, figure, numbers)
                is Figure.Ellipse -> EllipseBody(held, figure, numbers)
                is Figure.Polygon -> figure.corners().ifEmpty { null }?.let { corners -> PolygonBody(held, corners.map(numbers::add)) }
            }
            else -> null
        }
    }
}

private class PadBody(held: HeldItem, private val center: PointAt) : Body(held) {
    override val points = listOf(center)

    override fun anchor(anchor: Constraint.Anchor, index: Int) = center.takeIf { anchor == Constraint.Anchor.CENTER }

    override fun changed(numbers: Numbers): BoardItem? {
        val at = numbers.pointAt(center)
        return (item as Pad).takeIf { it.at != at }?.copy(at = at)
    }
}

internal class DimensionBody(held: HeldItem, dimension: Dimension, numbers: Numbers) : Body(held) {
    private val start = numbers.add(dimension.start)
    private val end = dimension.takeIf { it.kind is Dimension.Straight || it.kind is Dimension.Radial }?.let { numbers.add(it.end) }
    override val points = listOfNotNull(start, end)

    override fun anchor(anchor: Constraint.Anchor, index: Int) = ends(anchor, start, end)

    override fun changed(numbers: Numbers): BoardItem? {
        val old = item as Dimension
        val new = old.copy(start = numbers.pointAt(start), end = end?.let(numbers::pointAt) ?: old.end)
        if (new.start == old.start && new.end == old.end) return null
        val kind = old.kind as? Dimension.Radial ?: return new
        fun knee(of: Dimension) = of.end + (of.end - of.start).resized(kind.leaderLength)
        return new.copy(text = new.text.moved(knee(new) - knee(old)) as BoardText)
    }
}

internal class SegmentBody(held: HeldItem, private val start: PointAt, private val end: PointAt) : Body(held) {
    /** The number that is the length it has to have. */
    var length: Int? = null
    override val points = listOf(start, end)
    override val line = LineAt(start, end)

    override fun anchor(anchor: Constraint.Anchor, index: Int) = ends(anchor, start, end)

    override fun others(dragged: Constraint.Member) = listOfNotNull(opposite(dragged.anchor))

    fun opposite(anchor: Constraint.Anchor): PointAt? = ends(anchor, end, start)

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Segment
        val new = Figure.Segment(numbers.pointAt(start), numbers.pointAt(end))
        fun Figure.Segment.isShort() = (end - start).toReal().length < LEAST
        return if (new == old || (new.isShort() && !old.isShort())) null else figure(new)
    }
}

private class BezierBody(held: HeldItem, private val start: PointAt, private val end: PointAt) : Body(held) {
    override val points = listOf(start, end)

    override fun anchor(anchor: Constraint.Anchor, index: Int) = ends(anchor, start, end)

    override fun others(dragged: Constraint.Member) = listOfNotNull(ends(dragged.anchor, end, start))

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Bezier
        val (first, last) = numbers.pointAt(start) to numbers.pointAt(end)
        if (first == old.start && last == old.end) return null
        return figure(Figure.Bezier(first, old.startControl + (first - old.start), old.endControl + (last - old.end), last))
    }
}

private class RectangleBody(held: HeldItem, figure: Figure.Rectangle, private val start: PointAt, private val end: PointAt) : Body(held) {
    override val points = listOf(start, end)
    private val left = if (figure.start.x <= figure.end.x) start.x else end.x
    private val right = if (left == start.x) end.x else start.x
    private val top = if (figure.start.y <= figure.end.y) start.y else end.y
    private val bottom = if (top == start.y) end.y else start.y
    private val corners = listOf(PointAt(left, top), PointAt(right, top), PointAt(right, bottom), PointAt(left, bottom))

    override fun anchor(anchor: Constraint.Anchor, index: Int) = if (anchor == Constraint.Anchor.VERTEX) corners.getOrNull(index) else null

    override fun others(dragged: Constraint.Member) =
        if (dragged.anchor == Constraint.Anchor.VERTEX) listOf(corners[(dragged.index + 2) % corners.size]) else emptyList()

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Rectangle
        val new = old.copy(start = numbers.pointAt(start), end = numbers.pointAt(end))
        val isFlat = (abs(new.end.x - new.start.x) < LEAST && abs(old.end.x - old.start.x) >= LEAST) ||
            (abs(new.end.y - new.start.y) < LEAST && abs(old.end.y - old.start.y) >= LEAST)
        if (new == old || isFlat) return null
        return figure(new.copy(cornerRadius = minOf(old.cornerRadius, (minOf(new.box.width, new.box.height) / 2).toInt())))
    }
}

internal class PolygonBody(held: HeldItem, override val points: List<PointAt>) : Body(held) {
    override fun anchor(anchor: Constraint.Anchor, index: Int) = if (anchor == Constraint.Anchor.VERTEX) points.getOrNull(index) else null

    override fun others(dragged: Constraint.Member) =
        if (dragged.anchor == Constraint.Anchor.VERTEX) points.filterIndexed { i, _ -> i != dragged.index } else emptyList()

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Polygon
        val new = points.map(numbers::pointAt)
        return if (new == old.line.points.toList()) null else figure(Figure.Polygon(Polyline(new, old.line.isClosed)))
    }
}

private class CircleBody(held: HeldItem, private val center: PointAt, override val radius: Int) : Body(held) {
    override val points = listOf(center)
    override val circle = CircleAt(center, radius)

    override fun anchor(anchor: Constraint.Anchor, index: Int) = center.takeIf { anchor == Constraint.Anchor.CENTER }

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Circle
        val at = numbers.pointAt(center)
        val length = numbers.lengthAt(radius).rounded()
        return if (at == old.center && length == old.radius) null else figure(Figure.Circle(at, length))
    }
}

internal class ArcBody(held: HeldItem, figure: Figure.Arc, numbers: Numbers) : Body(held) {
    val center = numbers.add(figure.center)
    override val radius = numbers.addLength(figure.radius.toDouble())
    private val start = numbers.add(figure.start)
    private val end = numbers.add(figure.end)
    val startAngle = numbers.addAngle(center, start)
    val endAngle = numbers.addAngle(center, end)
    override val points = listOf(center, start, end)
    override val circle = CircleAt(center, radius)

    init {
        for ((point, angle) in listOf(start to startAngle, end to endAngle)) {
            for (isY in listOf(false, true)) {
                numbers.system.add(OnCircleAt(point, center, radius, angle, isY), RelationSystem.STRUCTURE)
            }
        }
    }

    private fun Numbers.addAngle(center: PointAt, p: PointAt) =
        system.add(atan2(system[p.y] - system[center.y], system[p.x] - system[center.x]))

    override fun anchor(anchor: Constraint.Anchor, index: Int) =
        if (anchor == Constraint.Anchor.CENTER) center else ends(anchor, start, end)

    override fun others(dragged: Constraint.Member): List<PointAt> = when (dragged.anchor) {
        Constraint.Anchor.START -> listOf(center, end)
        Constraint.Anchor.END -> listOf(center, start)
        Constraint.Anchor.CENTER -> listOf(start, end)
        else -> emptyList()
    }

    override fun keepsRadius(dragged: Constraint.Member) =
        dragged.anchor == Constraint.Anchor.START || dragged.anchor == Constraint.Anchor.END

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Arc
        val length = numbers.lengthAt(radius)
        if (length < LEAST && old.radius >= LEAST) return null
        val at = numbers.pointAt(center)
        val from = numbers.pointAt(start)
        val to = numbers.pointAt(end)
        if (from == old.start && to == old.end && at == old.center) return null
        val first = atan2((from.y - at.y).toDouble(), (from.x - at.x).toDouble())
        val last = atan2((to.y - at.y).toDouble(), (to.x - at.x).toDouble()).let { if (it < first) it + 2 * PI else it }
        val middle = (first + last) / 2
        val mid = Point((at.x + length * cos(middle)).rounded(), (at.y + length * sin(middle)).rounded())
        return figure(Figure.Arc.through(from, mid, to))
    }
}

internal class EllipseBody(held: HeldItem, figure: Figure.Ellipse, numbers: Numbers) : Body(held) {
    private val center = numbers.add(figure.center)
    private val focus: PointAt
    override val radius: Int
    private val start: PointAt?
    private val end: PointAt?
    private val angles: Pair<Int, Int>?

    /** How the larger radius lies, which no constraint changes. */
    val fixed: List<Int>

    init {
        val curve = figure.curve()
        val large = curve.majorRadius.toDouble()
        val small = curve.minorRadius.toDouble()
        val focal = sqrt(large * large - small * small) / Numbers.UNIT
        val x = focal * cos(curve.rotation.radians)
        val y = focal * sin(curve.rotation.radians)
        val system = numbers.system
        focus = system.addPoint(system[center.x] + x, system[center.y] + y)
        radius = numbers.addLength(small)
        fixed = listOf(system.add(x), system.add(y))
        system.add(Apart(center.x, focus.x, fixed[0]), RelationSystem.STRUCTURE)
        system.add(Apart(center.y, focus.y, fixed[1]), RelationSystem.STRUCTURE)
        if (figure.isArc) {
            start = numbers.add(curve.start)
            end = numbers.add(curve.end)
            angles = system.add(curve.startAngle.radians) to system.add(curve.endAngle.radians)
            for ((point, angle) in listOf(start to angles.first, end to angles.second)) {
                for (isY in listOf(false, true)) {
                    system.add(OnEllipseAt(point, EllipseAt(center, focus, radius), angle, isY), RelationSystem.STRUCTURE)
                }
            }
        } else {
            start = null
            end = null
            angles = null
        }
    }

    /** The numbers that are its angles. */
    val turns: List<Int> get() = angles?.toList().orEmpty()

    override val points = listOfNotNull(center, focus, start, end)
    override val leading = listOfNotNull(center, start, end)
    override val ellipse = EllipseAt(center, focus, radius)

    override fun anchor(anchor: Constraint.Anchor, index: Int) = when (anchor) {
        Constraint.Anchor.CENTER -> center
        Constraint.Anchor.START -> start
        Constraint.Anchor.END -> end
        else -> null
    }

    override fun changed(numbers: Numbers): BoardItem? {
        val old = (item as BoardShape).figure as Figure.Ellipse
        val x = numbers.lengthAt(focus.x) - numbers.lengthAt(center.x)
        val y = numbers.lengthAt(focus.y) - numbers.lengthAt(center.y)
        val focal = hypot(x, y)
        val small = numbers.lengthAt(radius)
        val was = old.curve()
        val new = Figure.Ellipse(
            numbers.pointAt(center),
            sqrt(focal * focal + small * small).rounded(),
            small.rounded(),
            if (focal > 1.0) Angle.ofRadians(atan2(y, x)) else was.rotation,
            angles?.let { Angle.ofRadians(numbers.system[it.first]) },
            angles?.let { Angle.ofRadians(numbers.system[it.second]) },
        )
        fun isSame(a: Angle, b: Angle) = abs((a - b).normalized180().degrees) < SAME_ANGLE
        val isSame = new.center == was.center && new.majorRadius == was.majorRadius && new.minorRadius == was.minorRadius &&
            isSame(new.rotation, was.rotation) && isSame(new.startAngle ?: was.startAngle, was.startAngle) &&
            isSame(new.endAngle ?: was.endAngle, was.endAngle)
        return if (isSame) null else figure(new)
    }

    private companion object {
        const val SAME_ANGLE = 1e-6
    }
}
