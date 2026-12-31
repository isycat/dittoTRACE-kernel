package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.geometry.Segment
import dittotrace.geometry.toReal
import dittotrace.model.Uuid

private val BoardItem.shape: Figure? get() = (this as? BoardShape)?.figure

private val Figure?.isRound: Boolean get() = this is Figure.Circle || this is Figure.Arc

private val Figure?.isCurved: Boolean get() = isRound || this is Figure.Ellipse

/** The radius of a circle or an arc. */
internal val Figure.roundRadius: Int?
    get() = when (this) {
        is Figure.Circle -> radius
        is Figure.Arc -> radius
        else -> null
    }

/** How many whole items a constraint of this kind is about, and whether it can be about those of these [figures]. Null: about places. */
private fun Constraint.Kind.fits(figures: List<Figure?>): Boolean = when (this) {
    Constraint.Kind.PARALLEL, Constraint.Kind.PERPENDICULAR, Constraint.Kind.EQUAL_LENGTH, Constraint.Kind.COLLINEAR ->
        figures.size == 2 && figures.all { it is Figure.Segment }
    Constraint.Kind.ANGULAR_DIMENSION -> figures.size == 2 && figures.all { it is Figure.Segment && it.start != it.end }
    Constraint.Kind.HORIZONTAL, Constraint.Kind.VERTICAL, Constraint.Kind.FIXED_LENGTH -> figures.singleOrNull() is Figure.Segment
    Constraint.Kind.CONCENTRIC -> figures.size == 2 && figures.all { it.isCurved }
    Constraint.Kind.EQUAL_RADIUS -> figures.size == 2 && figures.all { it.isRound }
    Constraint.Kind.OFFSET -> figures.size == 2 && (figures.all { it is Figure.Segment } || figures.all { it.isRound })
    Constraint.Kind.FIXED_RADIUS -> figures.size == 1 && figures[0].isRound
    Constraint.Kind.ARC_ANGLE -> figures.singleOrNull() is Figure.Arc
    Constraint.Kind.TANGENT ->
        figures.size == 2 &&
            (figures.all { it.isRound } || (figures.any { it is Figure.Segment } && figures.any { it.isCurved }))
    else -> false
}

/** The length or angle that a constraint of this kind has where it is met by [figures] as they are. */
private fun Constraint.Kind.measured(figures: List<Figure?>): Double? = when (this) {
    Constraint.Kind.FIXED_LENGTH -> (figures[0] as Figure.Segment).run { (end - start).toReal().length }
    Constraint.Kind.FIXED_RADIUS -> figures[0]?.roundRadius?.toDouble()
    Constraint.Kind.ARC_ANGLE -> (figures[0] as Figure.Arc).sweep.degrees
    Constraint.Kind.ANGULAR_DIMENSION -> {
        val (a, b) = figures.map { figure -> (figure as Figure.Segment).run { Segment(start, end) } }
        cornerAngle(a, b)
    }
    else -> null
}

/** A constraint of this kind on [items] as wholes, its value as they have it now. Null where it can not be about them. */
fun Constraint.Kind.on(items: List<BoardItem>, id: Uuid = Uuid.random()): Constraint? {
    val figures = items.map { it.shape }
    if (!fits(figures)) return null
    return Constraint(id, this, items.map { Constraint.Member(it.id) }, measured(figures))
}

/** Whether this constraint says the same of the same places as [other], whatever their order. */
fun Constraint.repeats(other: Constraint): Boolean = kind == other.kind && members.isNotEmpty() &&
    members.size == other.members.size && members.groupingBy { it }.eachCount() == other.members.groupingBy { it }.eachCount()

/**
 * This board with its constraints as they must be after the corners of the [polygon] changed: those from [index] on are [by] places
 * later, and where [by] is below 0 the corner at [index] is gone. Constraints on that go with it.
 */
fun Board.withCornersShifted(polygon: Uuid, index: Int, by: Int): Board = edited {
    this@withCornersShifted.items.forEach { handle, item ->
        if (item !is Constraint) return@forEach
        fun Constraint.Member.isCorner() = id == polygon && anchor == Constraint.Anchor.VERTEX
        if (by < 0 && item.members.any { it.isCorner() && it.index == index }) {
            remove(handle)
        } else if (item.members.any { it.isCorner() && it.index >= index }) {
            set(
                handle,
                item.copy(
                    members = item.members.map {
                        if (it.isCorner() &&
                            it.index >= index
                        ) {
                            it.copy(index = it.index + by)
                        } else {
                            it
                        }
                    },
                ),
            )
        }
    }
}
