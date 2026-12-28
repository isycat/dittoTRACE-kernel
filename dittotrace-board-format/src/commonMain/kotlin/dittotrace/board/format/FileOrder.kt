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
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.yaml.YamlWriter

/**
 * The order of what is in a footprint file. It is KiCad's, but where that would let the ids decide, what a file says of the items does,
 * so that the ids that a program gave change nothing. Items of which a file says the same stay as they are.
 */
internal object FileOrder {
    private val NO_NETS = Nets()
    private val EMPTY = Footprint(Uuid.NIL, LibraryId("", ""), Layer.FRONT_COPPER)

    private fun <T : BoardItem> bySaying(part: (T) -> Footprint): Comparator<T> =
        Comparator { a, b -> compareBytes(writeFootprint(part(a)), writeFootprint(part(b))) }

    val pads: Comparator<Pad> = ItemOrder.pads(bySaying { EMPTY.copy(pads = listOf(it.contents().copy(id = Uuid.NIL))) })
    val drawings: Comparator<BoardDrawing> =
        ItemOrder.footprintDrawings(last = bySaying { EMPTY.copy(drawings = listOf(it.contents().renewed { Uuid.NIL })) })
    val points: Comparator<ReferencePoint> = ItemOrder.points(last = bySaying { EMPTY.copy(points = listOf(it.copy(id = Uuid.NIL))) })
    val zones: Comparator<Zone> = ItemOrder.zones(NO_NETS, bySaying { EMPTY.copy(zones = listOf(it.contents().copy(id = Uuid.NIL))) })

    /** The order of the areas of a [board]. */
    fun areas(board: Board): Comparator<Zone> {
        fun said(area: Zone) = YamlWriter(PLACES).also { AreaWriter(board, emptySet(), listOf(area)).write(it) }.toByteArray()
        return ItemOrder.zones(board.nets) { a, b -> compareBytes(said(a), said(b)) }
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return a.size.compareTo(b.size)
    }
}
