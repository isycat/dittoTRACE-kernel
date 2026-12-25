package dittotrace.board.editing

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.ItemKey
import dittotrace.board.LocalGrid
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.TableBody
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.find
import dittotrace.board.itemAt
import dittotrace.board.members
import dittotrace.board.moved
import dittotrace.board.replace
import dittotrace.board.withMembers
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline

/** The point that says where [item] is. For a group it is the middle of those of its members. Null for what is nowhere. */
fun Board.placeOf(item: BoardItem): Point? {
    if (item.members.isEmpty()) return item.ownPlace()
    val places = withMembers(listOf(item.id)).mapNotNull { items[it].ownPlace() }
    return places.map { Box.ofCorners(it, it) }.reduceOrNull(Box::merged)?.center
}

internal fun BoardItem.ownPlace(): Point? = when (this) {
    is Footprint -> at
    is Pad -> at
    is Via -> at
    is TrackSegment -> start
    is TrackArc -> start
    is BoardShape -> figure.place()
    is BoardText -> at
    is BoardTextBox -> outline.place()
    is Dimension -> start
    is Zone -> outline?.outline?.start()
    is BoardTable -> body.place()
    is GeneratedTable -> body.place()
    is Barcode -> at
    is BoardPicture -> at
    is AlignmentTarget -> at
    is ReferencePoint -> at
    is LocalGrid -> at
    is DrillMap -> offset
    else -> null
}

private fun TableBody.place(): Point? = cells.firstOrNull()?.box?.outline?.place()

private fun Figure.place(): Point? = when (this) {
    is Figure.Segment -> start
    is Figure.Rectangle -> start
    is Figure.Circle -> center
    is Figure.Arc -> center
    is Figure.Ellipse -> center
    is Figure.Bezier -> start
    is Figure.Polygon -> line.start()
}

private fun Polyline.start(): Point? = if (size == 0) null else points[0]

/** Where the item [key] is on the board, also where it is in a footprint. */
internal fun Board.placeOf(key: ItemKey): Point? {
    if (key.part == ItemKey.Part.WHOLE) return items.find(key.handle)?.let(::placeOf)
    return items.find(key)?.ownPlace()?.let((items[key.handle] as Footprint).transform::apply)
}

/** Moves the item [key], with its members, by [way] on the board. */
internal fun Board.withMoved(key: ItemKey, way: Point): Board = when {
    way == Point.ZERO -> this

    key.part == ItemKey.Part.WHOLE -> edited {
        withMembers(listOf(items[key.handle].id)).forEach { set(it, items[it].moved(way)) }
    }

    else -> edited {
        val frame = (get(key.handle) as Footprint).transform
        replace(key, checkNotNull(itemAt(key)).moved(frame.undo(way + frame.offset)))
    }
}
