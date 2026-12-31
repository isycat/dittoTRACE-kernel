package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.withSizes
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.handles.Handle
import dittotrace.handles.HandleId
import dittotrace.handles.ItemHandles
import dittotrace.handles.TurnedBox

/** The handles of the cell in [row] and [column]: the middle of its right side for its width, and that of its lower side for its height. */
fun BoardTable.cellHandles(row: Int, column: Int): ItemHandles<BoardItem> = CellHandles(this, row, column)

private fun BoardTableCell.frame(): TurnedBox {
    val outline = box.outline as? Figure.Rectangle ?: Figure.Rectangle(Point.ZERO, Point.ZERO)
    return TurnedBox(outline.box, LEAST_SIDE, box.content.format.angle.normalized())
}

private class CellHandles(private val table: BoardTable, private val row: Int, private val column: Int) : ItemHandles<BoardItem> {
    private val cell = table.body.cell(row, column)
    private val frame = cell.frame()

    override val all: List<Handle> get() = frame.corners.let { corners ->
        listOf(
            Handle(HandleId(WIDTH), Segment(corners[1], corners[2]).center),
            Handle(HandleId(HEIGHT), Segment(corners[2], corners[3]).center),
        )
    }

    override fun moved(id: HandleId, to: Point): BoardItem = with(table.body) {
        val corner = frame.upright(to)
        if (id.index == WIDTH) {
            val last = column + maxOf(cell.columnSpan, 1) - 1
            table.withSizes(columnWidths.with(column, last, corner.x - frame.box.left), rowHeights)
        } else {
            val last = row + maxOf(cell.rowSpan, 1) - 1
            table.withSizes(columnWidths, rowHeights.with(row, last, corner.y - frame.box.top))
        }
    }

    /** These sizes with [last] changed so that all from [first] to it are [whole] together. */
    private fun List<Int>.with(first: Int, last: Int, whole: Int): List<Int> = toMutableList().also {
        it[last] = maxOf(LEAST_SIDE, whole - subList(first, last).sum())
    }

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem {
        val places = all
        return ids.sorted().fold(table) { now, id -> now.cellHandles(row, column).moved(id, places[id.index].at + way) as BoardTable }
    }

    private companion object {
        const val WIDTH = 0
        const val HEIGHT = 1
    }
}
