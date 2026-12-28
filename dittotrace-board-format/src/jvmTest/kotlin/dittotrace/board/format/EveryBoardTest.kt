package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardTable
import dittotrace.board.Footprint
import dittotrace.board.project.ruleSettings
import dittotrace.board.project.withExclusions
import dittotrace.board.rules.Exclusion
import dittotrace.board.view.TextBoxForm
import dittotrace.drawing.FontSource
import dittotrace.files.Json
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.ownOfBoard
import dittotrace.settings.format.sharedByBoards
import dittotrace.settings.format.toFreeze
import java.io.File
import java.util.stream.Stream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
            val contents = contents(name) ?: return@map null
            val shelves = BoardShelves().updated(mapOf("main" to contents.board))
            val files = writeBoardFiles(contents, "main", shelves)
            val before = shelves.toByteArrays() + ("board" to files.board) + ("copper" to files.copper)
            val opened = runCatching {
                readBoardFiles(files.board, "main", shelves.readAgain(), files.copper)
            }.getOrElse { return@map "$name: $it" }
            val again = opened.shelves.updated(mapOf("main" to opened.board))
            val second = writeBoardFiles(opened.contents, "main", again)
            val after = again.toByteArrays() + ("board" to second.board) + ("copper" to second.copper)
            val changed = (before.keys + after.keys).filterNot { before[it].contentEquals(after[it]) }
            if (changed.isEmpty()) null else "$name: $changed\n" + firstChange(before[changed[0]], after[changed[0]])
        }.toList().filterNotNull()
        assertEquals("", wrong.sorted().joinToString("\n\n"))
    }

    @Test
    fun acceptedFaultsStayOnTheirItems() {
        val with = boards().map { it to contents(it) }.filter { it.second?.accepted.orEmpty().isNotEmpty() }.toList()
        assertTrue(with.size > 2)
        for ((name, contents) in with) {
            val before = checkNotNull(contents)
            val after = saved(before).contents
            assertEquals(
                before.accepted.map {
                    fault(it, before.board)
                }.toSet(),
                after.accepted.map { fault(it, after.board) }.toSet(),
                name,
            )
        }
    }

    @Test
    fun turnedTablesLookTheSame() {
        val board = kicadBoard("qa/data/pcbnew/$TURNED_TABLE")
        fun frames(board: Board) = board.all<Footprint>().flatMap { it.drawings }.filterIsInstance<BoardTable>().flatMap { it.body.cells }
            .map { cell ->
                val form = TextBoxForm(cell.box, cell.box.content.text, FontSource.NONE)
                "${cell.box.content.text} ${form.corners} ${form.text.box} ${form.text.lineBox}"
            }.sorted()
        val frames = frames(board)
        assertTrue(frames.size > 1)
        assertEquals(frames, frames(saved(board).board))
    }

    /** What a fault says, with what its items are in place of their ids. */
    private fun fault(fault: Exclusion, board: Board): List<Any?> = listOf(fault.check, fault.at, fault.layer, fault.comment) +
        fault.items.map { id ->
            val item = board.handles[id]?.let { board.items[it] }
                ?: board.all<Footprint>().firstNotNullOfOrNull { part -> part.items.find { it.id == id } }
            item?.let { it::class.simpleName + " on " + it.layers }
        }

    /** The board called [name] with what its project and its rule file say; null where [readable] gives none. */
    private fun contents(name: String): BoardContents? {
        val board = readable(name) ?: return null
        fun file(extension: String) = File("../build/kicad/$name.$extension").takeIf { it.exists() }?.readText()
        val project = file("kicad_pro")?.let { runCatching { Json.parse(it) }.getOrNull() } as? Json.Object ?: return BoardContents(board)
        val accepted = ruleSettings(project).exclusions
        return BoardContents(
            board,
            BoardSettings(project.withExclusions(emptyList()).ownOfBoard(), file("kicad_dru")),
            accepted,
            project.sharedByBoards().toFreeze(),
        )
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
        const val TURNED_TABLE = "embedded_table_rotated_legacy_v10"

        val WRITTEN_ANOTHER_WAY = setOf(
            // The name of an embedded model without the model itself, which nothing can use.
            "issue25265",
            "issue25303",
            // The corners of turned table cells are in another order, see turnedTablesLookTheSame.
            TURNED_TABLE,
        )
    }
}
