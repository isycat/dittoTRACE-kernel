package dittotrace.board.format

import dittotrace.board.Board
import java.io.File
import java.util.stream.Stream
import kotlin.test.Test
import kotlin.test.assertEquals

class EveryBoardTest {
    private fun boards(): Stream<String> {
        val root = File("../build/kicad")
        return root.walk().filter { it.extension == "kicad_pcb" }.map { it.relativeTo(root).path.removeSuffix(".kicad_pcb") }.toList()
            .parallelStream()
    }

    /** The rows that only one of the first item before and the first after has. */
    private fun rows(found: List<String>): List<String> {
        val before = found.filter { it.startsWith("- ") }
        val after = found.filter { it.startsWith("+ ") }
        val first = before.firstOrNull()?.lines()?.drop(1).orEmpty()
        val second = after.minByOrNull { (it.lines() - first.toSet()).size + (first - it.lines().toSet()).size }?.lines()?.drop(1).orEmpty()
        return listOf(found[0].lines()[0], "${before.size} before, ${after.size} after") + (first - second.toSet()).map { "-$it" } +
            (second - first.toSet()).map { "+$it" }
    }

    @Test
    fun nothingIsLostOnAnyOfKicadsBoards() {
        val wrong = boards().filter { it.substringAfterLast('/') !in WRITTEN_ANOTHER_WAY }.map { name ->
            val board = readable(name) ?: return@map null
            val found = runCatching { differences(board, saved(board).board) }.getOrElse { return@map "$name: $it" }
            if (found.isEmpty()) null else "$name: ${found.size}\n" + rows(found).take(SHOWN).joinToString("\n")
        }.toList().filterNotNull()
        assertEquals("", wrong.sorted().joinToString("\n\n"))
    }

    @Test
    fun savingAgainChangesNoByte() {
        val wrong = boards().map { name ->
            val board = readable(name) ?: return@map null
            val shelves = BoardShelves().updated(mapOf("main" to board))
            val files = writeBoardFiles(board, "main", shelves)
            val before = shelves.toByteArrays() + ("board" to files.board) + ("copper" to files.copper)
            val opened = runCatching {
                readBoardFiles(files.board, "main", shelves.readAgain(), files.copper)
            }.getOrElse { return@map "$name: $it" }
            val again = opened.shelves.updated(mapOf("main" to opened.board))
            val second = writeBoardFiles(opened.board, "main", again)
            val after = again.toByteArrays() + ("board" to second.board) + ("copper" to second.copper)
            val changed = (before.keys + after.keys).filterNot { before[it].contentEquals(after[it]) }
            if (changed.isEmpty()) null else "$name: $changed\n" + firstChange(before[changed[0]], after[changed[0]])
        }.toList().filterNotNull()
        assertEquals("", wrong.sorted().joinToString("\n\n"))
    }

    /** The board called [name], or null where even KiCad's format does not allow it. */
    private fun readable(name: String): Board? = runCatching { kicadBoard(name) }.getOrNull()

    private fun firstChange(before: ByteArray?, after: ByteArray?): String {
        val first = before?.decodeToString().orEmpty().lines()
        val second = after?.decodeToString().orEmpty().lines()
        val at = first.zip(second).indexOfFirst { (a, b) -> a != b }.coerceAtLeast(0)
        return (first.drop(at).take(SHOWN).map { "-$it" } + second.drop(at).take(SHOWN).map { "+$it" }).joinToString("\n")
    }

    private companion object {
        const val SHOWN = 12

        val WRITTEN_ANOTHER_WAY = setOf(
            // The name of an embedded model without the model itself, which nothing can use.
            "issue25265",
            "issue25303",
            // The corners of turned table cells are in another order.
            "embedded_table_rotated_legacy_v10",
        )
    }
}
