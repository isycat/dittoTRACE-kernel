package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Via
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ViaIdsTest {
    private val board = kicadBoard("qa/data/pcbnew/issue25580")

    private fun Board.vias() = all<Via>().sortedBy { it.id }

    private fun Board.with(vararg vias: Via): Board {
        val places = handles
        return edited { for (via in vias) set(places.getValue(via.id), via) }
    }

    private fun written(board: Board): Pair<BoardShelves, ByteArray> {
        val shelves = BoardShelves().updated(mapOf("main" to board))
        return shelves to writeBoardFiles(BoardContents(board), "main", shelves).board
    }

    private fun Board.savedAndOpened(): Board = written(this).let { (shelves, file) -> readBoardFiles(file, "main", shelves).board }

    /** The board as a file says it in which no via has an id. */
    private fun withoutIds(): Pair<Board, ByteArray> {
        val (shelves, file) = written(board)
        val old = file.decodeToString().lines().joinToString("\n") { if ("via " in it) it.replace(ID, "") else it }.encodeToByteArray()
        return readBoardFiles(old, "main", shelves).board to old
    }

    private fun assertKept(board: Board) = assertEquals(board.vias().places(), board.savedAndOpened().vias().places())

    private fun List<Via>.places() = map { it.id to it.at }

    private fun Via.beside() = copy(at = at + Point(STEP, 0))

    @Test
    fun viasKeepTheirIds() {
        assertTrue(board.vias().size > 1)
        assertKept(board)
    }

    @Test
    fun filesWithoutIdsOpenAndStayAsTheyAre() {
        val (opened, file) = withoutIds()
        assertFalse(ID in file.decodeToString().lines().filter { "via " in it }.joinToString())
        assertEquals(board.vias().map { it.at }.toSet(), opened.vias().map { it.at }.toSet())
        assertContentEquals(file, written(opened).second)
    }

    @Test
    fun aMovedViaIsStillTheSame() {
        for (start in listOf(board, withoutIds().first)) {
            val moved = start.vias().first().beside()
            val opened = start.with(moved).savedAndOpened()
            assertEquals(moved.at, opened.vias().single { it.id == moved.id }.at)
            assertKept(opened)
        }
    }

    @Test
    fun aViaInThePlaceOfAnotherIsAnother() {
        for (start in listOf(board, withoutIds().first)) {
            val old = start.vias().first()
            val new = old.copy(id = Uuid(1, 2))
            val opened = start.edited {
                remove(start.handles.getValue(old.id))
                add(new)
            }.savedAndOpened()
            assertEquals(new.id, opened.vias().single { it.at == old.at }.id)
            assertTrue(opened.vias().none { it.id == old.id })
            // The old one can also go on elsewhere, while the new one is where it was.
            val both = start.with(old.beside()).edited { add(new) }
            assertKept(both)
        }
    }

    @Test
    fun viasThatChangePlacesKeepTheirIds() {
        for (start in listOf(board, withoutIds().first)) {
            val (one, other) = start.vias().groupBy { it.net }.values.firstOrNull { it.size > 1 } ?: start.vias()
            assertNotEquals(one.at, other.at)
            val swapped = start.with(one.copy(at = other.at), other.copy(at = one.at))
            val opened = swapped.savedAndOpened().vias().associateBy { it.id }
            assertEquals(other.at, opened.getValue(one.id).at)
            assertEquals(one.at, opened.getValue(other.id).at)
            assertKept(swapped)
        }
    }

    private companion object {
        val ID = Regex(" id [0-9a-f-]{36}")
        const val STEP = 100_000
    }
}
