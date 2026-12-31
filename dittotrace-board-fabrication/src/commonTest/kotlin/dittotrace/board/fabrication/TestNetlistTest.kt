package dittotrace.board.fabrication

import dittotrace.board.rules.RuleBook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TestNetlistTest {
    private fun RuleBook.records(options: TestNetlistOptions = TestNetlistOptions()): List<String> =
        testNetlistFile(facts, options).lines.dropLast(1)

    private fun pad(number: String, net: String, layers: String = "\"F.Cu\" \"F.Mask\"", shape: String = "rect", hole: String = "") =
        "(pad \"$number\" ${if (hole.isEmpty()) "smd" else "thru_hole"} $shape (at 0 0 90) (size 2.54 1.27) $hole (layers $layers) (net \"$net\"))"

    @Test
    fun everyPlaceOfANetHasALine() {
        val hole = pad("2", "gnd", "\"*.Cu\" \"*.Mask\"", "oval", "(drill 0.8)")
        val lines = book(via(x = 1, more = "(net \"gnd\")") + footprint("R1", pad("1", "vcc") + hole, at = "25.4 -2.54 90")).records()
        val expected = """
            P  JOB   test
            P  CODE  00
            P  UNITS CUST 0
            P  arrayDim   N
            P  VER   IPC-D-356A
            P  IMAGE PRIMARY
            317GND              VIA        MD0118PA00X+000394Y+000000X0236Y0000R000 S3
            317GND              R1    -2    D0315PA00X+010000Y+001000X1000Y0500R270 S0
            327VCC              R1    -1          A01X+010000Y+001000X1000Y0500R270 S2
            999
        """.trimIndent().lines()
        assertEquals(expected, lines.map { it.trimEnd() })
        assertTrue(lines.all { it.length == LINE_WIDTH })
    }

    @Test
    fun aNetWhoseNameDoesNotFitGetsAnotherOne() {
        val nets = listOf("Data", "DATA", "a name with far more than fourteen letters", "N/C", "")
        val lines = book(footprint("U1", nets.withIndex().joinToString("") { (i, net) -> pad("$i", net) })).records()
        val aliases = lines.filter { it.startsWith("P  NNAME") }.associate { it.substring(14).trim() to it.substring(8, 13) }
        assertEquals(setOf("Data", "DATA", "a?name?with?far?more?than?fourteen?letters", "N/C"), aliases.keys)
        assertEquals(aliases.size, aliases.values.toSet().size)
        assertEquals(aliases.values.toSet() + "N/C", lines.filter { it.startsWith("327") }.map { it.substring(3, 17).trim() }.toSet())
    }

    @Test
    fun padsWithoutANetCanBeLeftOut() {
        val book = book(footprint("U1", pad("1", "") + pad("2", "A")))
        fun pads(options: TestNetlistOptions) = book.records(options).count { it.startsWith("327") }
        assertEquals(2, pads(TestNetlistOptions()))
        assertEquals(1, pads(TestNetlistOptions(hasUnconnected = false)))
    }

    @Test
    fun aSurfacePadIsTouchedWhereItsCopperIs() {
        fun place(kind: String) = book(
            footprint(
                "U1",
                "(pad \"1\" $kind rect (at 0 0) (size 2.54 1.27) (drill ${if (kind == "smd") "" else "0.8 "}(offset 2.54 0)) " +
                    "(layers \"*.Cu\" \"*.Mask\") (net \"A\"))",
                at = "0 0",
            ),
        ).records().single { it.substring(3, 17).trim() == "A" }.substring(42, 49)
        assertEquals("+001000", place("smd"))
        assertEquals("+000000", place("thru_hole"))
    }

    @Test
    fun onlyWhatHasAPinIsAnEndOfItsNet() {
        val lines = kicadBook("issue3812").records().filter { it.startsWith("3") }
        val (vias, pads) = lines.partition { it.substring(20, 26).trim() == "VIA" }
        val (unnamed, named) = pads.partition { it.substring(27, 31).isBlank() }
        assertTrue(vias.isNotEmpty() && unnamed.isNotEmpty() && named.isNotEmpty())
        assertTrue((vias + unnamed).all { it[31] == 'M' })
        assertTrue(named.all { it[31] == ' ' })
        assertEquals(1, vias.map { it.substringAfterLast('S').trim() }.toSet().size)
        assertEquals(lines.map { it.substring(3, 17) }.sorted(), lines.map { it.substring(3, 17) })
    }

    @Test
    fun aBlindViaSaysWhichLayersItJoins() {
        val lines = kicadBook("issue10697").records()
        val blind = lines.indices.filter { lines[it].startsWith("307") }
        assertEquals(7, blind.size)
        for (i in blind) {
            assertEquals(LINE_WIDTH, lines[i].length)
            assertEquals("A01", lines[i].substring(38, 41))
            assertEquals(" S", lines[i].substring(71, 73))
            assertEquals("L01L03", lines[i].substring(74))
            assertEquals("027" + lines[i].substring(3, 17), lines[i + 1].substring(0, 17))
            assertEquals("A01", lines[i + 1].substring(38, 41))
            assertEquals("X0125", lines[i + 1].substring(57, 62))
        }
    }

    private companion object {
        const val LINE_WIDTH = 80
    }
}
