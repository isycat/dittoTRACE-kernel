package dittotrace.board.constraints

import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.model.Uuid
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min

/** A [constraint] that a new shape seems to be meant to have. Where it does not quite meet it yet, it [needsSolving]. */
data class SuggestedConstraint(val constraint: Constraint, val needsSolving: Boolean = false)

/** How near an end must be to be at a place, in nanometres. */
private const val AT = 10_000.0

/** How near a place must be to a line for the line to be meant to pass through it. */
private const val BESIDE = 250_000.0

/** By how much two directions may differ and be meant to be one. */
private const val SAME_DIRECTION = 10 * PI / 180

/**
 * The constraints that [shape], just drawn, is meant to have with what it touches on its layer, which must be that of these places.
 * If [withAxis], a line along an axis of the board is to stay so.
 */
fun ConstraintPlaces.suggestedFor(shape: BoardShape, withAxis: Boolean = false): List<SuggestedConstraint> = Suggestions(this, shape).run {
    when (val figure = shape.figure) {
        is Figure.Circle -> bindCenter(figure.center)
        is Figure.Ellipse -> bind(figure)
        is Figure.Segment -> bindEnds(figure.start, figure.end)
        is Figure.Arc -> bindEnds(figure.start, figure.end)
        is Figure.Bezier -> bindEnds(figure.start, figure.end)
        is Figure.Rectangle -> bindEnds(figure.start, figure.end)
        is Figure.Polygon -> Unit
    }
    if (withAxis) (shape.figure as? Figure.Segment)?.let(::keepOnAxis)
    found
}

private class Suggestions(private val places: ConstraintPlaces, private val shape: BoardShape) {
    val found = ArrayList<SuggestedConstraint>()
    private val present = places.board.all<Constraint>().toList()
    private val whole = Constraint.Member(shape.id)

    private fun suggest(kind: Constraint.Kind, needsSolving: Boolean, vararg members: Constraint.Member) {
        val constraint = Constraint(Uuid.random(), kind, members.toList())
        if (present.none(constraint::repeats) && found.none { constraint.repeats(it.constraint) }) {
            found += SuggestedConstraint(constraint, needsSolving)
        }
    }

    fun bindCenter(center: Point) {
        val own = Constraint.Member(shape.id, Constraint.Anchor.CENTER)
        val target = places.nearestAnchor(center, AT, listOf(own))
        if (target?.anchor == Constraint.Anchor.CENTER) {
            suggest(Constraint.Kind.CONCENTRIC, false, Constraint.Member(target.id), whole)
        } else if (target != null) {
            suggest(Constraint.Kind.COINCIDENT, false, own, target)
        } else {
            val outline = places.nearestOutline(center, AT, withCurves = true)
            if (outline != null && outline.id != shape.id) {
                suggest(Constraint.Kind.POINT_ON_LINE, false, own, Constraint.Member(outline.id))
            }
        }
    }

    fun bind(ellipse: Figure.Ellipse) {
        if (ellipse.isArc) ellipse.curve().run { bindEnds(start, end) } else bindCenter(ellipse.center)
    }

    fun bindEnds(start: Point, end: Point) {
        val ends = listOf(Constraint.Anchor.START to start, Constraint.Anchor.END to end)
        val bindings = places.bindings(shape.id, start, end, AT)
        val touched = ArrayList<Pair<Point, Uuid>>()
        for ((anchor, target) in bindings) {
            touched += ends.first { it.first == anchor }.second to target.id
            suggest(Constraint.Kind.COINCIDENT, false, Constraint.Member(shape.id, anchor), target)
        }
        for ((anchor, at) in ends.filter { end -> bindings.none { it.end == end.first } }) {
            val outline = places.nearestOutline(at, AT, withCurves = true)?.takeIf { it.id != shape.id } ?: continue
            val kind = if (outline.figure.isMiddle(at)) Constraint.Kind.MIDPOINT else Constraint.Kind.POINT_ON_LINE
            touched += at to outline.id
            suggest(kind, false, Constraint.Member(shape.id, anchor), Constraint.Member(outline.id))
        }
        (shape.figure as? Figure.Segment)?.let(::passThroughPlaces)
        for ((at, id) in touched) if (id != shape.id) places.shape(id)?.let { touch(it, at) }
    }

    private fun Figure.isMiddle(at: Point) = this is Figure.Segment && (at - (start + (end - start) / 2)).toReal().length <= AT

    private fun passThroughPlaces(line: Figure.Segment) {
        if (line.start == line.end) return
        val bound = ArrayList<Point>()
        places.forEachBeside(Segment(line.start, line.end), BESIDE) { member, at ->
            val isAtEnd = (at - line.start).toReal().length <= BESIDE || (at - line.end).toReal().length <= BESIDE
            if (member.id != shape.id && !isAtEnd && bound.none { (at - it).toReal().length <= AT }) {
                bound += at
                suggest(Constraint.Kind.POINT_ON_LINE, true, member, whole)
            }
        }
    }

    private fun touch(target: BoardShape, at: Point) {
        val isCurved = shape.figure is Figure.Arc || target.figure.roundRadius != null
        val own = shape.figure.directionAt(at) ?: return
        val other = target.figure.directionAt(at) ?: return
        val apart = abs((own - other) % PI)
        if (isCurved &&
            min(apart, PI - apart) <= SAME_DIRECTION
        ) {
            suggest(Constraint.Kind.TANGENT, true, Constraint.Member(target.id), whole)
        }
    }

    /** The direction in radians, either way, in which a line or a circle passes through [at]. */
    private fun Figure.directionAt(at: Point): Double? {
        val along = when (this) {
            is Figure.Segment -> end - start
            is Figure.Circle -> (at - center).perpendicular
            is Figure.Arc -> (at - center).perpendicular
            else -> Point.ZERO
        }
        return if (along == Point.ZERO) null else atan2(along.y.toDouble(), along.x.toDouble())
    }

    fun keepOnAxis(line: Figure.Segment) {
        if (line.start == line.end) return
        if (line.start.y == line.end.y) {
            suggest(Constraint.Kind.HORIZONTAL, false, whole)
        } else if (line.start.x == line.end.x) {
            suggest(Constraint.Kind.VERTICAL, false, whole)
        }
    }
}
