package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid

/** This board with its items changed to meet [constraint], which is on it, or a refusal where they can not. */
private fun Board.met(constraint: Constraint): Outcome<Board> {
    if (!constraint.isDriving) return Outcome.Done(this)
    val solution = withMet(constraint, referencesOf(constraint))
    return if (solution.isSolved) Outcome.Done(solution.board) else Outcome.Refused("The items can not meet the constraint")
}

/** Puts a constraint on a board and changes the items that it is about to meet it. */
data class AddConstraint(val constraint: Constraint) : Command<Board> {
    override val name get() = "Add Constraint"

    override fun applyTo(design: Board): Outcome<Board> {
        val known = design.handles[constraint.id]
        if (known != null) return Outcome.Refused("Some items are on the board already", listOf(known))
        if (constraint.members.any { design.constrainable(it.id) == null }) return Outcome.Refused("Some items are not on the board")
        return design.edited { add(constraint) }.met(constraint)
    }
}

/** What a dimension shows. */
sealed interface DimensionText {
    /** The [length] that what it measures is given, held by a constraint with [id] where there is none yet. */
    data class Length(val length: Int, val id: Uuid) : DimensionText

    /** What it measures. */
    data object Measured : DimensionText

    data class Written(val text: String) : DimensionText
}

/** Changes what the dimension at the handle [item] shows, and with that how long things are where it says so. */
data class ChangeDimension(val item: Int, val shown: DimensionText) : Command<Board> {
    override val name get() = "Change Dimension"

    override fun applyTo(design: Board): Outcome<Board> {
        val dimension = design.items.find(item) as? Dimension ?: return Outcome.Refused("The item is not a dimension", listOf(item))
        return when (shown) {
            is DimensionText.Measured -> Outcome.Done(design.withLengthMeasured(dimension))
            is DimensionText.Written -> Outcome.Done(design.withLengthWritten(dimension, shown.text))
            is DimensionText.Length -> {
                val board = design.withLengthSet(dimension, shown.length, shown.id)
                    ?: return Outcome.Refused("The dimension can not have that length", listOf(item))
                board.met(checkNotNull(board.lengthConstraintOf(dimension)))
            }
        }
    }
}
