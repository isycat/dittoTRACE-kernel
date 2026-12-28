package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.ItemOrder
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.Zone
import dittotrace.board.files.writeFootprint
import dittotrace.board.renewed
import dittotrace.drawing.format.FileOrder
import dittotrace.drawing.format.FileShelf
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.yaml.YamlWriter

/** The orders of what is on boards. They are KiCad's, but the ids that a program gave have no part in them. */
internal object BoardOrder {
    private val NO_NETS = Nets()
    private val EMPTY = Footprint(Uuid.NIL, LibraryId("", ""), Layer.FRONT_COPPER)
    private val UNDECIDED = Comparator<BoardItem> { _, _ -> 0 }

    val pads: FileOrder<Pad> =
        FileOrder(ItemOrder.pads(UNDECIDED)) { writeFootprint(EMPTY.copy(pads = listOf(it.contents().copy(id = Uuid.NIL)))) }
    val drawings: FileOrder<BoardDrawing> = FileOrder(ItemOrder.footprintDrawings(last = UNDECIDED)) {
        writeFootprint(EMPTY.copy(drawings = listOf(it.contents().renewed { Uuid.NIL })))
    }
    val points: FileOrder<ReferencePoint> =
        FileOrder(ItemOrder.points(last = UNDECIDED)) { writeFootprint(EMPTY.copy(points = listOf(it.copy(id = Uuid.NIL)))) }
    val zones: FileOrder<Zone> =
        FileOrder(ItemOrder.zones(NO_NETS, UNDECIDED)) { writeFootprint(EMPTY.copy(zones = listOf(it.contents().copy(id = Uuid.NIL)))) }

    /** The order of what is drawn on a [board], whose pictures are on the shelf [files]. */
    fun drawings(board: Board, files: FileShelf): FileOrder<BoardDrawing> = FileOrder(ItemOrder.drawings(UNDECIDED)) { item ->
        val writer = DrawingWriter(board, emptySet(), files)
        YamlWriter(PLACES).also { with(writer) { it.drawing(item) } }.toByteArray()
    }

    /** The order of the areas of a [board]. */
    fun areas(board: Board): FileOrder<Zone> = FileOrder(ItemOrder.zones(board.nets, UNDECIDED)) { area ->
        YamlWriter(PLACES).also { AreaWriter(board, emptySet(), listOf(area)).write(it) }.toByteArray()
    }
}
