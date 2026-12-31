package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.isHeld
import dittotrace.geometry.Point
import dittotrace.handles.HandleId
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.random.Random

/** The board as [change] makes it, unless the item at [handle] is not there, is locked or can not have it. */
private fun Board.changed(handle: Int, change: Board.() -> Board?): Outcome<Board> = when {
    handle !in items -> Outcome.Refused("Some items are not on the board", listOf(handle))
    isHeld(handle) -> Outcome.Refused("Some items are locked", listOf(handle))
    else -> change()?.let { Outcome.Done(it) } ?: Outcome.Refused("The item can not have its corners changed so", listOf(handle))
}

/** Gives the outline of an item one corner more at the place nearest to [at]. Lines and arcs are parted there. */
data class AddCorner(val item: Int, val at: Point, val seed: Uuid) : Command<Board> {
    override val name get() = "Add Corner"

    override fun applyTo(design: Board): Outcome<Board> = design.changed(item) { withCornerAdded(item, at, Random(seed.high xor seed.low)) }
}

/** Takes a corner of an outline away. */
data class RemoveCorner(val item: Int, val corner: HandleId) : Command<Board> {
    override val name get() = "Remove Corner"

    override fun applyTo(design: Board): Outcome<Board> = design.changed(item) { withCornerRemoved(item, corner) }
}

/** Cuts a corner of an outline off. */
data class CutCorner(val item: Int, val corner: HandleId) : Command<Board> {
    override val name get() = "Chamfer Corner"

    override fun applyTo(design: Board): Outcome<Board> = design.changed(item) { withCornerCut(item, corner) }
}
