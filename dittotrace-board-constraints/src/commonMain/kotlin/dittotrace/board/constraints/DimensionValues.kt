package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.model.Uuid

/** Where the value that a dimension shows comes from. */
enum class DimensionValue {
    /** From what it measures. */
    MEASURED,

    /** From the user, and what it measures is made to have it. */
    SET,

    /** From the user, as a text that says nothing about what it measures. */
    WRITTEN,
}

private fun Dimension.startsAt() = Constraint.Member(id, Constraint.Anchor.START)

private fun Dimension.endsAt() = Constraint.Member(id, Constraint.Anchor.END)

/** Whether this kind of dimension measures a length, which can be set. */
val Dimension.hasLength: Boolean get() = kind is Dimension.Straight || kind is Dimension.Radial

/** The constraint that has the length of [dimension] as its value. */
fun Board.lengthConstraintOf(dimension: Dimension): Constraint? = all<Constraint>().find {
    it.kind == Constraint.Kind.FIXED_LENGTH && it.members.size == 2 && it.members.toSet() == setOf(
        dimension.startsAt(),
        dimension.endsAt(),
    )
}

/** What the place [member] is bound to by constraints of [kind], in either order. */
private fun Board.boundTo(member: Constraint.Member, kind: Constraint.Kind): Sequence<Constraint.Member> =
    all<Constraint>().asSequence().filter { it.kind == kind && it.members.size == 2 && member in it.members }
        .map { it.members.first { other -> other != member } }

/** Whether both ends of [dimension] are bound to places on other items, those of a radius to one circle or arc. */
fun Board.hasBoundEnds(dimension: Dimension): Boolean {
    if (dimension.kind !is Dimension.Radial) {
        return listOf(dimension.startsAt(), dimension.endsAt()).all { end ->
            boundTo(end, Constraint.Kind.COINCIDENT).any { it.id != dimension.id && positionOf(it) != null }
        }
    }
    val onRim = boundTo(dimension.endsAt(), Constraint.Kind.POINT_ON_LINE).toSet()
    return boundTo(dimension.startsAt(), Constraint.Kind.COINCIDENT).any { center ->
        center.anchor == Constraint.Anchor.CENTER && Constraint.Member(center.id) in onRim &&
            (constrainable(center.id)?.item as? BoardShape)?.figure?.roundRadius != null
    }
}

/** Whether the length of [dimension] can be set: something must follow it. */
fun Board.canSetLengthOf(dimension: Dimension): Boolean =
    dimension.hasLength && (lengthConstraintOf(dimension)?.isDriving == true || hasBoundEnds(dimension))

fun Board.valueOf(dimension: Dimension): DimensionValue = when {
    lengthConstraintOf(dimension)?.isDriving == true -> DimensionValue.SET
    dimension.value.override != null -> DimensionValue.WRITTEN
    else -> DimensionValue.MEASURED
}

private fun Board.withOverride(dimension: Dimension, override: String?): Board =
    edited { set(this@withOverride.handles.getValue(dimension.id), dimension.copy(value = dimension.value.copy(override = override))) }

/**
 * This board with a constraint that gives [dimension] the [length], null where it can not be set. What the dimension measures is as
 * long only once the constraint is met: see [withMet].
 */
fun Board.withLengthSet(dimension: Dimension, length: Int, id: Uuid = Uuid.random()): Board? {
    if (length <= 0 || !canSetLengthOf(dimension)) return null
    val existing = lengthConstraintOf(dimension)
    val board = withOverride(dimension, null)
    return board.edited {
        if (existing == null) {
            add(Constraint(id, Constraint.Kind.FIXED_LENGTH, listOf(dimension.startsAt(), dimension.endsAt()), length.toDouble()))
        } else {
            set(board.handles.getValue(existing.id), existing.copy(value = length.toDouble(), isDriving = true))
        }
    }
}

private fun Board.withoutLength(dimension: Dimension): Board {
    val constraint = lengthConstraintOf(dimension) ?: return this
    return edited { remove(this@withoutLength.handles.getValue(constraint.id)) }
}

/** This board with [dimension] showing what it measures. */
fun Board.withLengthMeasured(dimension: Dimension): Board =
    if (dimension.hasLength) withoutLength(dimension).withOverride(dimension, null) else this

/** This board with [dimension] showing [text]. */
fun Board.withLengthWritten(dimension: Dimension, text: String): Board =
    if (dimension.hasLength) withoutLength(dimension).withOverride(dimension, text) else this
