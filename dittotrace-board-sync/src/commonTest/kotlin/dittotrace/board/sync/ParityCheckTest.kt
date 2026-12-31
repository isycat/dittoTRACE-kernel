package dittotrace.board.sync

import dittotrace.board.rules.BoardCheck
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ParityCheckTest {
    private val project = """{"text_variables": {"DOCS": "docs"}}"""

    private fun faults(value: String, sheet: String, partValue: String, partSheet: String): List<String> {
        val datasheet = "(property \"Datasheet\" \"$sheet\" (at 0 0 0) (layer \"F.Fab\") (hide yes))"
        val board = board(resistor("R1", symbol = 1, value = value, extra = datasheet))
        val part = component("R1", 1, value = partValue, extra = "(datasheet \"$partSheet\")")
        return board.differencesFrom(netlist(part), project).map { it.text }
    }

    /** KiCad's issue 25687: variables are resolved before fields are compared. */
    @Test
    fun fieldsAreComparedAsTheyAreShown() {
        assertEquals(emptyList(), faults("1k", "\${DOCS}/part.pdf", "1k", "docs/part.pdf"))
        assertEquals(emptyList(), faults("\${DOCS}", "", "docs", ""))
        assertTrue("Datasheet" in faults("1k", "\${DOCS}/other.pdf", "1k", "docs/part.pdf").single())
        assertTrue("Value" in faults("2k", "", "1k", "").single() || "value" in faults("2k", "", "1k", "").single())
    }

    @Test
    fun eachKindOfDifferenceIsFound() {
        val board = board(
            resistor("R1", "1" to "A", "2" to "B", symbol = 1) + resistor("R1") +
                resistor("R2", "1" to "A", symbol = 2, source = "TestLib:R_0805") +
                resistor("R9") + resistor("H1", extra = "(attr board_only)"),
        )
        val netlist = netlist(
            component("R1", 1) + component("R2", 2) + component("R3", 3),
            net("A", "R1.1", "R2.1") + net("C", "R1.2", "R2.2"),
        )
        val counts = board.differencesFrom(netlist).groupingBy { it.check }.eachCount()
        assertEquals(
            mapOf(
                BoardCheck.DUPLICATE_FOOTPRINT to 1,
                BoardCheck.MISSING_FOOTPRINT to 1,
                BoardCheck.EXTRA_FOOTPRINT to 1,
                BoardCheck.NET_CONFLICT to 2,
                BoardCheck.DIFFERS_FROM_SYMBOL to 1,
            ),
            counts,
        )
    }

    @Test
    fun aVariantIsComparedAsItIs() {
        val alternative = """(variants (variant (name "Alt") (property (name "dnp") (value "1")) (fields (field (name "Value") "2k"))))"""
        val netlist = netlist(component("R1", 1, extra = alternative))
        val board = board(resistor("R1", symbol = 1))
        assertEquals(0, board.differencesFrom(netlist).size)
        assertEquals(2, board.differencesFrom(netlist, variant = "Alt").size)
        assertEquals(0, board.updatedBy(netlist).board.differencesFrom(netlist, variant = "Alt").size)
    }
}
