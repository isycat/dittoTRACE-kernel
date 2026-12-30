package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.Constraint
import dittotrace.geometry.Point
import dittotrace.model.Uuid

/** A move of whole items and of single places on others, which goes as far as the constraints let it, with the rest following. */
class PlacesMove private constructor(private val state: DragState, private val ids: Set<Uuid>, private val places: Set<Constraint.Member>) {
    val board: Board get() = state.board

    /** Moves them by [way] from where the move began, or as near to that as they can get. Null where the constraints can't be met. */
    fun moveBy(way: Point): Solution? {
        state.rewind()
        val model = state.model
        if ((state.isBroken && !model.isFreeWith(ids)) || !model.moveTowards(ids, places, way)) {
            state.rewind()
            return null
        }
        val changed = LinkedHashSet<Uuid>()
        return Solution(state.apply(changed), isSolved = true, changed = changed)
    }

    companion object {
        /** Begins to move the items [ids] and the [places]; null where no constraint is about any of them. */
        fun of(board: Board, ids: Set<Uuid>, places: Set<Constraint.Member>): PlacesMove? {
            val state = DragState.of(board, ids + places.map { it.id }) ?: return null
            return PlacesMove(
                state,
                ids.filterTo(LinkedHashSet()) {
                    it in state.model
                },
                places.filterTo(LinkedHashSet()) { it.id !in ids },
            )
        }
    }
}
