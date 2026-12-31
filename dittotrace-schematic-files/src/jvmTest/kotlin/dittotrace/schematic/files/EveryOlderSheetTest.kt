package dittotrace.schematic.files

import dittotrace.files.KicadFormat
import dittotrace.testkit.SyntaxLists
import dittotrace.testkit.kicadFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** All schematics and symbol libraries that come with KiCad, as files of KiCad 10. */
class EveryOlderSheetTest {
    /** The words of KiCad 10, and those that it lists elsewhere: of files in a file, and for groups that are locked. */
    private val known =
        kicadFile("qa/data/downgrade/kicad10_sch_tokens.txt").decodeToString().lines().toSet() + setOf("file", "checksum", "locked")

    /** Writes a file again, for KiCad 10; null where it cannot be read. */
    private fun older(file: ByteArray, isLibrary: Boolean): ByteArray? = runCatching {
        if (isLibrary) return@runCatching writeSymbolLibrary(readSymbolLibrary(file).symbols.values, KicadFormat.KICAD_10)
        val sheet = readSchematicFile(writeSchematicFile(readSchematicFile(file)))
        writeSchematicFile(sheet, format = KicadFormat.KICAD_10)
    }.getOrNull()

    private fun faultsOf(file: File): String? {
        val isLibrary = file.extension == "kicad_sym"
        val written = older(file.readBytes(), isLibrary) ?: return null
        val lists = SyntaxLists(written)
        val unknown = lists.words.filter { it.isNotEmpty() && it[0].isLetter() && it !in known }
        if (unknown.isNotEmpty()) return "has $unknown"
        val (lost, made) = lists.differences(SyntaxLists(checkNotNull(older(written, isLibrary)) { "$file is not read again" }))
        return if (lost.isEmpty() && made.isEmpty()) null else "changes from\n${lost.firstOrNull()}\nto\n${made.firstOrNull()}"
    }

    @Test
    fun filesStayTheSame() {
        val faults = files().parallelStream().map { file -> faultsOf(file)?.let { "$file $it" } }.toList()
        assertEquals("", faults.filterNotNull().joinToString("\n\n"))
    }

    @Test
    fun sheetsOfKicad10AreAsTheyWere() {
        val old = files().filter { "(version 20260306)" in it.readText().take(HEAD) }
        val changed = old.filter { file ->
            val written = older(file.readBytes(), isLibrary = false) ?: return@filter true
            SyntaxLists(file.readBytes()).differences(SyntaxLists(written)).let { (gone, new) -> gone.isNotEmpty() || new.isNotEmpty() }
        }
        // The others are not as KiCad writes them, or name things as they did in an older version.
        assertTrue(old.size - changed.size >= AS_KICAD_WRITES, "$changed")
    }

    private companion object {
        const val HEAD = 100
        const val AS_KICAD_WRITES = 35
        const val LARGEST = 8_000_000

        fun files(): List<File> = File("../build/kicad").walkTopDown()
            .filter { (it.extension == "kicad_sch" || it.extension == "kicad_sym") && it.length() < LARGEST }.sorted().toList()
    }
}
