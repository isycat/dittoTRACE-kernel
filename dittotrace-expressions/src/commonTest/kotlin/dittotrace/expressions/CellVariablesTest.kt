package dittotrace.expressions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CellVariablesTest {
    @Test
    fun addressesGoOnAfterZ() {
        val expected = mapOf(0 to "A0", 25 to "Z0", 26 to "AA0", 27 to "AB0", 51 to "AZ0", 52 to "BA0", 701 to "ZZ0", 702 to "AAA0")
        for ((column, address) in expected) {
            assertEquals(address, CellVariables.address(0, column))
            assertEquals(0 to column, CellVariables.place(address))
        }
        assertEquals("AA1", CellVariables.address(1, 26))
        for (wrong in listOf("", "12", "A", "A-B")) assertNull(CellVariables.place(wrong), wrong)
    }

    @Test
    fun cellsReadOthers() {
        val cell = CellVariables(1, 2, 3, 30) { row, column -> "$row/$column" }
        val expected = mapOf(
            "ROW" to "1",
            "COL" to "2",
            "ADDR" to "C1",
            "CELL(\"aa2\")" to "2/26",
            "CELL( 2 , 1 )" to "2/1",
            "CELL(\"A3\")" to "<Unresolved: Cell A3 not found>",
            "CELL(-1, 0)" to "<Unresolved: Cell -1, 0 not found>",
            "CELL(\"1\")" to "<Unresolved: Invalid cell address: 1>",
            "CELL(a,b)" to "<Unresolved: Invalid cell coordinates: a,b>",
            "CELL(a)" to "<Unresolved: Invalid CELL() syntax: a>",
        )
        for ((name, text) in expected) assertEquals(text, cell.textOf(name), name)
        assertNull(cell.textOf("VALUE"))
    }
}
