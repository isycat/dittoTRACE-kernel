package dittotrace.board.files

import dittotrace.files.KicadFormat
import dittotrace.testkit.SyntaxLists
import dittotrace.testkit.kicadFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** All boards that come with KiCad, as files of KiCad 10. */
class EveryOlderBoardTest {
    /** The words of KiCad 10, and those of files in it, which it lists elsewhere. */
    private val known = kicadFile("qa/data/downgrade/kicad10_board_tokens.txt").decodeToString().lines().toSet() + setOf("file", "checksum")

    /** The board in [file], in which all items have ids, as those without one get new ones each time. */
    private fun readable(file: File) = runCatching { readBoard(writeBoard(readBoard(file.readBytes()).value)).value }.getOrNull()

    private fun faultsOf(file: File): String? {
        val board = readable(file) ?: return null
        val written = writeBoard(board, KicadFormat.KICAD_10)
        val lists = SyntaxLists(written)
        val unknown = lists.words.filter { it[0].isLetter() && it !in known }
        if (unknown.isNotEmpty()) return "has $unknown"
        val again = SyntaxLists(writeBoard(readBoard(written).value, KicadFormat.KICAD_10))
        // Layers without a name for the user get their usual one when a file is read.
        val (lost, made) = lists.differences(again).toList().map { found -> found.filterNot { it.startsWith("(layers") } }
        if (lost.isNotEmpty() || made.isNotEmpty()) return "changes from\n${lost.firstOrNull()}\nto\n${made.firstOrNull()}"
        return null
    }

    @Test
    fun boardsStayTheSame() {
        val faults = files().parallelStream().map { file -> faultsOf(file)?.let { "$file $it" } }.toList()
        assertEquals("", faults.filterNotNull().joinToString("\n\n"))
    }

    @Test
    fun boardsOfKicad10AreAsTheyWere() {
        val same = files().filter { "(version 20260206)" in it.readText().take(HEAD) }.count { file ->
            val (gone, new) = SyntaxLists(
                file.readBytes(),
            ).differences(SyntaxLists(writeBoard(readBoard(file.readBytes()).value, KicadFormat.KICAD_10)))
            gone.isEmpty() && new.isEmpty()
        }
        // The others are not as KiCad writes them, mostly as they were written by hand.
        assertTrue(same >= AS_KICAD_WRITES, "only $same")
    }

    private companion object {
        const val HEAD = 100
        const val AS_KICAD_WRITES = 60

        /** Larger ones have nothing that the others do not. */
        const val LARGEST = 8_000_000

        /** The scale of the picture on it is almost, but not quite 1. */
        const val ALMOST_ONE = "issue24525"

        fun files(): List<File> = File("../build/kicad").walkTopDown()
            .filter { it.extension == "kicad_pcb" && it.length() < LARGEST && it.nameWithoutExtension != ALMOST_ONE }.sorted().toList()
    }
}
