package dittotrace.expressions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NumberEntryTest {
    private fun entry(unit: MeasureUnit = MeasureUnit.MILLIMETER, vararg known: Pair<String, Double>) =
        NumberEntry(FixedSurroundings(), unit, known.toMap())

    private fun assertReads(expected: Double, text: String, entry: NumberEntry = entry()) =
        assertEquals(expected, assertNotNull(entry.read(text), text), 1e-9, text)

    @Test
    fun numbersAreReadInTheirUnits() {
        val table = mapOf(
            "" to 0.0,
            "1" to 1.0,
            "1.5" to 1.5,
            "1,5" to 1.5,
            "1mm" to 1.0,
            "1in" to 25.4,
            "1 in" to 25.4,
            "1+2" to 3.0,
            "1 + 10mm + 1\" + 1.5in + 500mil" to 87.2,
            "   1 +  2 " to 3.0,
            "1.5 + 0.2 + .1" to 1.8,
            "3 - 10" to -7.0,
            "1 + 2 + 10 + 1000.05" to 1013.05,
            "1 + 2 - 4 * 20 / 2" to -37.0,
            "(1)" to 1.0,
            "-(1 + (2 - 4)) * 20.8 / 2" to 10.4,
            "+2 - 1" to 1.0,
            "max(1,5) + 1" to 6.0,
        )
        for ((text, value) in table) assertReads(value, text)
        assertReads(1.0, "1\u00B0", entry(MeasureUnit.DEGREE))
    }

    @Test
    fun valuesCanHaveNames() {
        assertReads(2.0, "x = 1; 1 + x")
        assertReads(9.0, "x = 1; y = 2; 10 + x - y")
        assertReads(43.0, "1 + MoL", entry(known = arrayOf("MoL" to 42.0)))
        assertReads(4.0, "MoL = 3; 1 + MoL", entry(known = arrayOf("MoL" to 42.0)))
    }

    @Test
    fun whatMakesNoSenseIsNoNumber() {
        val wrong = listOf(
            "1+", "*2 + 1", "1 2", "(1)(2)", "1 \$ 2", "(1 + 2", "1 + 2)", "sdfsdf sdfsd", "1 / 0", "1 + unknown", ";", ";1", ";1;", "1;",
        )
        for (text in wrong) assertNull(entry().read(text), text)
    }

    @Test
    fun scalesAndExponentsGoWithNumbers() = check(
        """
        @{4k7} => 4700
        @{1m2} => 0.0012
        @{1E3} => 1000
        @{1e3} => 1000
        @{1E-3} => 0.001
        @{1E+3} => 1000
        @{1E} => 1e+18
        @{4.7k} => 4700
        """,
    )
}
