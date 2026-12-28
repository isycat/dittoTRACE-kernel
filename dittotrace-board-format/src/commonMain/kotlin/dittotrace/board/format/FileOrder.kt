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
import dittotrace.drawing.format.FileShelf
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.yaml.YamlWriter

/**
 * The order of what is in a file. It is KiCad's [order], but where that would let the ids decide, what a file [says] of the items does,
 * so that the ids that a program gave change nothing. Items of which a file says the same stay in the order they had.
 */
internal class FileOrder<T : BoardItem>(private val order: Comparator<in T>, private val says: (T) -> ByteArray) {
    fun sorted(items: List<T>): List<T> = if (items.size < 2) items else indices(items).map(items::get)

    /** The places of the [items] in their list, in order. */
    fun indices(items: List<T>): List<Int> {
        val sorted = items.indices.sortedWith(compareBy(order) { items[it] })
        val places = ArrayList<Int>(sorted.size)
        var start = 0
        for (end in 1..sorted.size) {
            if (end < sorted.size && order.compare(items[sorted[start]], items[sorted[end]]) == 0) continue
            val alike = sorted.subList(start, end)
            places += if (alike.size == 1) alike else alike.map { it to says(items[it]) }.sortedWith(BY_BYTES).map { it.first }
            start = end
        }
        return places
    }

    companion object {
        private val NO_NETS = Nets()
        private val EMPTY = Footprint(Uuid.NIL, LibraryId("", ""), Layer.FRONT_COPPER)
        private val UNDECIDED = Comparator<BoardItem> { _, _ -> 0 }
        private val BY_BYTES = Comparator<Pair<Int, ByteArray>> { (_, a), (_, b) -> compareBytes(a, b) }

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

        private fun compareBytes(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i].compareTo(b[i])
            return a.size.compareTo(b.size)
        }
    }
}
