package dittotrace.schematic.format

import dittotrace.schematic.Schematic
import dittotrace.schematic.files.loadSchematicProject
import java.io.File
import java.util.stream.Stream
import kotlin.test.Test
import kotlin.test.assertEquals

class EverySchematicTest {
    private val root = File("../build/kicad")

    private fun schematics(): Stream<String> =
        root.walk().filter { it.extension == "kicad_sch" }.map { it.relativeTo(root).path }.toList().parallelStream()

    /** The schematic whose top is the file called [name], or null where even KiCad's format does not allow it. */
    private fun readable(name: String): Schematic? = runCatching {
        val file = File(root, name)
        loadSchematicProject(file.name) { path -> File(file.parentFile, path).takeIf { it.isFile }?.readBytes() }?.schematic
    }.getOrNull()

    /** The rows that only one of the first item before and the most alike one after has. */
    private fun rows(before: List<String>, after: List<String>): List<String> {
        val first = before.firstOrNull()?.lines().orEmpty()
        val second = after.minByOrNull { (it.lines() - first.toSet()).size + (first - it.lines().toSet()).size }?.lines().orEmpty()
        return listOf(
            "${before.size} before, ${after.size} after",
            first.getOrElse(KIND) {
                ""
            },
        ) + (first - second.toSet()).map { "-$it" } +
            (second - first.toSet()).map { "+$it" }
    }

    @Test
    fun nothingIsLostOnAnyOfKicadsSchematics() {
        val wrong = schematics().map { name ->
            val schematic = readable(name) ?: return@map null
            val found = runCatching {
                differences(schematic, saved(schematic))
            }.getOrElse { return@map "$name: ${it.stackTraceToString().take(TRACE)}" }
            if (found.isEmpty()) {
                null
            } else {
                "$name: " +
                    found.map { (path, lists) -> path + "\n" + rows(lists.first, lists.second).take(SHOWN).joinToString("\n") }
                        .first()
            }
        }.toList().filterNotNull()
        assertEquals("", wrong.sorted().joinToString("\n\n"))
    }

    @Test
    fun savingAgainChangesNoByte() {
        val wrong = schematics().map { name ->
            val schematic = readable(name) ?: return@map null
            val shelves = SheetShelves().updated(schematic)
            val before = shelves.toByteArrays() + sheetFiles(schematic, shelves)
            val opened = runCatching {
                readSheetFiles(sheetFiles(schematic, shelves), schematic.tops, schematic.settings, shelves.readAgain())
            }.getOrElse { return@map "$name: $it" }
            val again = opened.shelves.updated(opened.schematic)
            val after = again.toByteArrays() + sheetFiles(opened.schematic, again)
            val changed = (before.keys + after.keys).filterNot { before[it].contentEquals(after[it]) }
            if (changed.isEmpty()) null else "$name: $changed\n" + firstChange(before[changed[0]], after[changed[0]])
        }.toList().filterNotNull()
        assertEquals("", wrong.sorted().joinToString("\n\n"))
    }

    private fun SheetShelves.toByteArrays() =
        symbols.toByteArrays().mapKeys { "parts/${it.key}" } + files.toByteArrays().mapKeys { "files/${it.key}" }

    private fun firstChange(before: ByteArray?, after: ByteArray?): String {
        val first = before?.decodeToString().orEmpty().lines()
        val second = after?.decodeToString().orEmpty().lines()
        val at = first.zip(second).indexOfFirst { (a, b) -> a != b }.coerceAtLeast(0)
        return (first.drop(at).take(SHOWN).map { "-$it" } + second.drop(at).take(SHOWN).map { "+$it" }).joinToString("\n")
    }

    private companion object {
        const val SHOWN = 14
        const val KIND = 7
        const val TRACE = 400
    }
}
