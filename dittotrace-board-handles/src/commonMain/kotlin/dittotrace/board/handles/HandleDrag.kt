package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.constraints.AnchorDrag
import dittotrace.board.constraints.AnchorPoint
import dittotrace.board.constraints.DragOptions
import dittotrace.board.constraints.anchorPoints
import dittotrace.board.constraints.withRadiusFollowed
import dittotrace.board.constraints.withShapesMet
import dittotrace.board.view.Form
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.handles.ArcHold
import dittotrace.handles.HandleId

/**
 * A drag of the handle [id] of the item [handle] on [board]. What constraints tie to it comes along. Each step begins from the board as
 * it was, so where the item ends up does not depend on the way there. [form] and [hold] are as for the handles themselves, and
 * [leads] as in [DragOptions].
 */
class HandleDrag(
    private val board: Board,
    private val handle: Int,
    private val id: HandleId,
    form: Form? = null,
    hold: ArcHold = ArcHold.CENTER,
    private val leads: Boolean = false,
) {
    private val item = board.items[handle]
    private val handles = requireNotNull(item.handles(form, hold)) { "an item without handles" }
    private val isHeld = item is BoardShape && board.isConstrained(item.id)

    /** The board with the handle at [to], or as near to it as the item and its constraints let it. */
    fun dragTo(to: Point): Board {
        val new = handles.moved(id, to)
        val changed = board.edited { set(handle, new) }
        return if (isHeld && new is BoardShape) changed.withConstraintsMet(new) else changed
    }

    /** The board as [dragTo] has it, without sides that have no length any more. */
    fun finish(to: Point): Board = dragTo(to).let { board ->
        val item = board.items[handle]
        val tidy = item.withoutEmptySides()
        if (tidy === item) board else board.edited { set(handle, tidy) }
    }

    private fun Board.withConstraintsMet(shape: BoardShape): Board {
        val place = shape.anchorOf(id)
        return when {
            place != null -> {
                val next = if (id.isSide && shape.figure is Figure.Polygon) shape.nextCorner(place) else null
                val drag = AnchorDrag.of(this@HandleDrag.board, place.of(shape))
                val options = DragOptions(together = next?.let { it.of(shape) to it.at }, leads = leads)
                drag?.dragTo(place.at, options)?.board ?: this
            }
            shape.figure is Figure.Rectangle || shape.figure is Figure.Polygon -> withShapesMet(listOf(shape.id)).board
            else -> withRadiusFollowed(shape.id).board
        }
    }

    private fun BoardShape.nextCorner(place: AnchorPoint): AnchorPoint? = anchorPoints().let { corners ->
        corners.find { it.index == (place.index + 1) % corners.size }
    }
}

/** The place that constraints know the handle [id] of this shape by. A side goes by the corner it starts at. Null where there is none. */
internal fun BoardShape.anchorOf(id: HandleId): AnchorPoint? {
    val anchor = when (figure) {
        is Figure.Segment -> listOf(Constraint.Anchor.START, Constraint.Anchor.END)
        is Figure.Bezier -> listOf(Constraint.Anchor.START, null, null, Constraint.Anchor.END)
        is Figure.Arc -> listOf(Constraint.Anchor.START, null, Constraint.Anchor.END, Constraint.Anchor.CENTER)
        is Figure.Circle -> listOf(Constraint.Anchor.CENTER)
        is Figure.Ellipse -> listOf(Constraint.Anchor.CENTER, null, null, Constraint.Anchor.START, Constraint.Anchor.END)
        is Figure.Rectangle, is Figure.Polygon -> return anchorPoints().find { it.index == id.index }
    }.getOrNull(id.index)
    return anchorPoints().find { it.anchor == anchor }
}
