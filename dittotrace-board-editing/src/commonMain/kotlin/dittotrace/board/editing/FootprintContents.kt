package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.Zone
import dittotrace.model.Table

/** What is in this footprint, but for its fields, on a board like [frame] with nothing else, so that it can be edited as a board is. */
fun Footprint.contents(frame: Board = Board()): Board = frame.copy(items = Table.of(contents()))

private fun Footprint.contents(): List<BoardItem> = pads + drawings + zones + points + groups + constraints

/** This footprint with the items of [board] in place of its own. Footprints among them give what is in them, and tracks are left out. */
fun Footprint.withContents(board: Board): Footprint {
    val contents = ArrayList<BoardItem>()
    board.items.forEach { _, item -> if (item is Footprint) contents += item.contents() else contents += item }
    return copy(
        pads = contents.filterIsInstance<Pad>(),
        drawings = contents.filterIsInstance<BoardDrawing>(),
        zones = contents.filterIsInstance<Zone>(),
        points = contents.filterIsInstance<ReferencePoint>(),
        groups = contents.filterIsInstance<Group>(),
        constraints = contents.filterIsInstance<Constraint>(),
    )
}
