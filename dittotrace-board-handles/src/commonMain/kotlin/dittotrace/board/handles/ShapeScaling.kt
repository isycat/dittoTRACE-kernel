package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.constraints.fixedPositions
import dittotrace.board.isHeld
import dittotrace.board.moved
import dittotrace.board.placed
import dittotrace.board.view.BoardView
import dittotrace.board.withMembers
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.corners
import dittotrace.geometry.toReal
import dittotrace.handles.Handle
import dittotrace.handles.HandleId
import dittotrace.handles.TurnedBox
import dittotrace.routing.at

/**
 * Several shapes that are scaled together, their lines with them, by the corners of the box around them, and moved by its middle. Each
 * step begins from the board as it was. Where a constraint holds a point of them, they are scaled about that and are not moved.
 */
class ShapeScaling private constructor(
    private val board: Board,
    private val shapes: List<Int>,
    private val box: Box,
    private val held: Point?,
) {
    val handles: List<Handle> = (box.corners().toList() + box.center).mapIndexed { i, at -> Handle(HandleId(i), at) }

    /** The board with the handle [id] at [to], or as near to it as the shapes can go while they keep their form. */
    fun dragTo(id: HandleId, to: Point): Board {
        if (id.index == CENTER) return if (held != null) board else changed { it.moved(to - box.center) as BoardShape }
        val corner = handles[id.index].at
        val factor = if (held == null) sizeWith(id.index, to) else alongArm(corner - held, to - held) ?: return board
        val scale = maxOf(factor, LEAST_SCALE)
        val fixed = held ?: box.center
        return changed { it.placed(Transform(-fixed)).placed(Transform(fixed, scaleX = scale, scaleY = scale)) as BoardShape }
    }

    private inline fun changed(change: (BoardShape) -> BoardShape): Board =
        board.edited { for (handle in shapes) set(handle, change(board.items[handle] as BoardShape)) }

    /** How much larger the box is with a corner at [to], by its mean side. */
    private fun sizeWith(corner: Int, to: Point): Double {
        val new = TurnedBox(box, LEAST_SIDE).withCorner(corner, to, Point.ZERO).box
        return (new.width / box.width.toDouble() + new.height / box.height.toDouble()) / 2
    }

    /** How much longer [new] is along [old]. Null for a corner so near the held point that a small step would be a large change. */
    private fun alongArm(old: Point, new: Point): Double? {
        val arm = old.toReal()
        val least = LEAST_ARM * Point(box.width.toInt(), box.height.toInt()).toReal().length
        return if (arm.length < least) null else arm.dot(new.toReal()) / arm.squaredLength
    }

    companion object {
        private const val CENTER = 4
        private const val LEAST_SCALE = 0.01

        /** How far a corner has to be from the held point, by the length of the diagonal. */
        private const val LEAST_ARM = 0.1

        /** The scaling of [items], shapes or groups of nothing else. Null where that cannot be, as where two points of them are held. */
        fun of(view: BoardView, items: List<Int>): ShapeScaling? {
            val board = view.board
            val all = board.withMembers(items.map { board.items[it].id }).filter { board.items[it] !is Group }.sorted()
            if (all.size < 2 || all.any { board.items[it] !is BoardShape || board.isHeld(it) }) return null
            val held = board.fixedPositions(all.mapTo(HashSet()) { board.items[it].id }).distinct()
            val box = all.fold(Box.EMPTY) { box, handle -> box.merged(view[ItemKey(handle)]?.box ?: Box.EMPTY) }
            val isFlat = box.isEmpty || box.width == 0L || box.height == 0L
            return if (held.size > 1 || isFlat) null else ShapeScaling(board, all, box, held.firstOrNull())
        }
    }
}
