package dittotrace.schematic.connectivity

import dittotrace.schematic.BusAlias
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BusSchemaTest {
    private fun parse(text: String, vararg aliases: Pair<String, List<String>>) =
        BusSchemas(aliases.map { (name, members) -> BusAlias(name, members) }).parse(text)

    private fun names(text: String) = assertNotNull(parse(text)).members.map { it.name }

    @Test
    fun formattedVectorsKeepTheirMarkup() {
        assertEquals(true, parse("~{BE[0..3]}")?.isVector)
        assertEquals(listOf("~{BE0}", "~{BE1}", "~{BE2}", "~{BE3}"), names("~{BE[0..3]}"))
        assertEquals(listOf("D1", "D2"), names("D_{[1..2]}"))
    }

    @Test
    fun zerosBeforeNumbersCount() {
        assertEquals(listOf("D01", "D02", "D03"), names("D[01..03]"))
        assertEquals(listOf("BUS.D01", "BUS.D1", "BUS.D01"), names("BUS{D01 D1 D01}"))
    }

    @Test
    fun quotesAndEscapesAreRead() {
        assertEquals(names("\"Data Bus\"[1..2]"), names("Data\\ Bus[1..2]"))
        assertEquals("Data Bus1", names("\"Data Bus\"[1..2]")[0])
        assertEquals("I^{2}C.R{slash}~{W}", names("I^{2}C{R{slash}~{W} D01}")[0])
        assertEquals(listOf("BUS.Net One", "BUS.Net Two", "BUS.R{slash}W"), names("BUS{\"Net One\" Net\\ Two R{slash}W}"))
    }

    @Test
    fun aliasesThatHoldThemselvesAreNoBuses() {
        assertNull(parse("{A}", "A" to listOf("B"), "B" to listOf("A")))
        assertNull(parse("{A}", "A" to listOf("A")))
    }

    @Test
    fun anAliasCanHaveANetOfItsOwnName() {
        assertEquals(listOf("a", "b", "c"), parse("{a}", "a" to listOf("a", "b", "c"))?.members?.map { it.name })
    }

    @Test
    fun otherTextIsNoBus() {
        for (text in listOf("D01", "Data Bus[0..3]", "BUS{A B")) assertNull(parse(text), text)
        for (range in listOf("-1..2", "1..-2", "..2", "1..", "1..2", "1..999999999999999999999999999999", "1..92233720368547758070")) {
            assertNull(parse(if (range == "1..2") "D[1..2" else "D[$range]"), range)
        }
    }

    @Test
    fun aRangeOfTooManyNetsIsNoBus() {
        assertNull(parse("D[0..9000000000000000000]"))
        assertNull(parse("B{D[0..9000000000000000000]}"))
    }

    @Test
    fun partsKeepTheWayTheyWereDeclared() {
        val bus = assertNotNull(parse("SYS{SERIAL D[0..1] PAIR}", "SERIAL" to listOf("I2C{SDA SCL}"), "PAIR" to listOf("P", "N")))
        assertEquals(
            listOf("SYS.I2C.SDA", "SYS.I2C.SCL", "SYS.D0", "SYS.D1", "SYS.P", "SYS.N"),
            bus.members.map { it.name },
        )
        assertEquals("I2C.SDA", bus.members[0].nameInBus)
        assertEquals(
            listOf(BusPart.Kind.GROUP, BusPart.Kind.VECTOR, BusPart.Kind.NET, BusPart.Kind.NET),
            bus.parts.map { it.kind },
        )
        assertEquals(listOf(2, 3), bus.parts[1].parts.map { it.member })
    }

    @Test
    fun numbersGoAfterTheNameOfAGroup() {
        val cases = mapOf(
            "MY\\ BUS{A B}" to "MY\\ BUS_1{A B}",
            "\"MY BUS\"{A B}" to "\"MY BUS\"_1{A B}",
            "R{slash}W\\ BUS{A}" to "R{slash}W\\ BUS_1{A}",
            "I^{2}C\\ BUS{A}" to "I^{2}C\\ BUS_1{A}",
            "G{lt}H{A}" to "G{lt}H_1{A}",
            "G{return}{A}" to "G{return}_1{A}",
            "{dblquote}MY BUS{dblquote}{A}" to "{dblquote}MY BUS{dblquote}_1{A}",
            "G{A}" to "G_1{A}",
        )
        for ((text, expected) in cases) {
            val bus = assertNotNull(parse(text), text)
            assertEquals(text, bus.numbered(text, 0))
            assertEquals(expected, bus.numbered(text, 1))
            val numbered = assertNotNull(parse(expected), expected)
            assertEquals(bus.name + "_1", numbered.name)
            assertEquals(bus.members.map { "${bus.name}_1" + it.name.substring(bus.name.length) }, numbered.members.map { it.name })
        }
    }

    @Test
    fun membersOfGroupsGoTogetherByName() {
        val first = assertNotNull(parse("A{X Y Z}"))
        assertEquals(listOf(1, 0, -1), first.membersIn(assertNotNull(parse("B{Y X}"))).toList())
        assertEquals(listOf(0, 1, -1), first.membersIn(assertNotNull(parse("D[4..5]"))).toList())
    }

    @Test
    fun theLastAliasOfANameCounts() {
        val bus = parse("{A}", "A" to listOf("X"), "A" to listOf("Y", "Z"))
        assertEquals(listOf("Y", "Z"), bus?.members?.map { it.localName })
    }
}
