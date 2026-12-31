package dittotrace.files

import dittotrace.syntax.SyntaxError
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryTableTest {
    private fun file(name: String) = kicadFile("qa/data/libraries/$name")

    private fun libraries(name: String) =
        findLibraries(LibraryTable.Kind.SYMBOLS, "libraries/$name", null, mapOf("KICAD11_SYMBOL_DIR" to "/usr/share/symbols")) {
            if (it.startsWith("libraries/")) file(it.removePrefix("libraries/")) else null
        }

    @Test
    fun emptyString() {
        assertFailsWith<SyntaxError> { LibraryTable.parse(ByteArray(0)) }
    }

    @Test
    fun parseAndConstruct() {
        val sizes = mapOf(
            "sym-lib-table" to 224,
            "fp-lib-table" to 146,
            "nested-symbols" to 6,
            "nested-disabled" to 4,
            "nested-hidden" to 4,
            "cycle" to 2,
        )
        for ((name, size) in sizes) {
            val table = LibraryTable.parse(file(name))
            assertEquals(size, table.rows.size, name)
            assertContentEquals(file(name), table.toFile(), name)
        }
        val edited = LibraryTable.parse(file("sym-hand-edited"))
        assertEquals(2, edited.rows.size)
        assertTrue(edited.rows.all { it.isHidden && it.isDisabled })
        assertEquals(6, assertFailsWith<SyntaxError> { LibraryTable.parse(file("corrupted")) }.line)
        assertFailsWith<SyntaxError> { LibraryTable.parse(file("truncated")) }
    }

    @Test
    fun nestedTablesDisabledHidden() {
        assertTrue(LibraryTable.parse(file("nested-disabled")).rows.single { it.type == LibraryTable.NESTED }.isDisabled)
        assertTrue(LibraryTable.parse(file("nested-hidden")).rows.single { it.type == LibraryTable.NESTED }.isHidden)
        assertEquals(3, libraries("nested-disabled").all.size)
        val hidden = libraries("nested-hidden").all
        assertTrue(hidden.size > 3)
        assertEquals(hidden.size - 3, hidden.count { it.isHidden })
    }

    @Test
    fun librariesOfNestedTablesAreFound() {
        val found = libraries("nested-symbols")
        assertEquals(emptyList(), found.problems)
        assertEquals("/usr/share/symbols/4xxx.kicad_sym", assertNotNull(found["4xxx"]).path)
        assertNull(found["Microcontrollers"])
        assertEquals("4xxx", found.at("/usr/share/symbols/4xxx.kicad_sym")?.name)
        assertTrue(found.all.size > 5)
    }

    @Test
    fun tablesThatNameEachOtherAreReadOnce() {
        val found = libraries("cycle")
        assertEquals(listOf("another table names it already"), found.problems.map { it.reason })
    }

    @Test
    fun aProjectsLibraryStandsForTheUsersOfThatName() {
        fun table(uri: String) =
            LibraryTable(LibraryTable.Kind.SYMBOLS, listOf(LibraryTable.Row("a", uri), LibraryTable.Row("b", uri + "b"))).toFile()
        val files = mapOf(
            "/user/table" to table("/x"),
            "/project/table" to table("\${KIPRJMOD}/y").decodeToString().replace("\"b\"", "\"c\"").encodeToByteArray(),
        )
        val found = findLibraries(LibraryTable.Kind.SYMBOLS, "/user/table", "/project/table", mapOf("KIPRJMOD" to "/project"), files::get)
        assertEquals(listOf("a" to "/project/y", "b" to "/xb", "c" to "/project/yb"), found.all.map { it.name to it.path })
        assertEquals(1, findLibraries(LibraryTable.Kind.FOOTPRINTS, "/user/table", null, emptyMap(), files::get).problems.size)
    }

    @Test
    fun quotedTextRoundTripsEscapes() {
        val text = "say \"hi\"\\line1\nline2\r"
        val table = LibraryTable.parse(
            "(sym_lib_table (lib (name \"x\") (descr \"say \\\"hi\\\"\\\\line1\\nline2\\r\")))".encodeToByteArray(),
        )
        assertEquals(text, table.rows.single().description)
        assertEquals(text, LibraryTable.parse(table.toFile()).rows.single().description)
        assertEquals("C:\\users", LibraryTable.parse("(fp_lib_table (lib (uri \"C:\\users\")))".encodeToByteArray()).rows.single().uri)
    }

    @Test
    fun optionsKeepBarsInTheirValues() {
        val options = mapOf("a" to "1|2", "b" to "", "c" to "x=y")
        assertEquals("a=1\\|2|b|c=x=y", libraryOptions(options))
        assertEquals(options, libraryOptions(" a=1\\|2|b||c=x=y"))
    }
}
