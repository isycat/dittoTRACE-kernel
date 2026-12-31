package dittotrace.nets

import dittotrace.drawing.Color
import dittotrace.work.mapInParallel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetClassTest {
    private fun classes(vararg all: NetClass) = NetClasses(classes = all.associateBy { it.name })

    private val power = NetClass("Power", priority = 1, trackWidth = 500_000, clearance = 300_000)
    private val fast = NetClass("HighSpeed", priority = 0, trackWidth = 100_000)

    @Test
    fun chainPatternAssignmentResolvesAndClears() {
        val classes = classes(fast)
        assertTrue("HighSpeed" in NetClassFinder(classes, listOf(NetPattern("DDR_DQ0", "HighSpeed")))["DDR_DQ0"])
        assertFalse("HighSpeed" in NetClassFinder(classes)["DDR_DQ0"])
    }

    @Test
    fun plainAndWildcardPatternsBothApply() {
        val nets = NetClassFinder(classes(power, fast).withPattern("VCC_3V3", "Power").withPattern("VCC_*", "HighSpeed"))
        assertEquals("HighSpeed,Power,Default", nets["VCC_3V3"].name)
        assertEquals(100_000, nets["VCC_3V3"].values.trackWidth)
        assertEquals(300_000, nets["VCC_3V3"].values.clearance)
        assertEquals("Power", nets["VCC_3V3"].source { it.clearance }?.name)
        assertEquals("HighSpeed,Default", nets["VCC_5V"].name)
        assertEquals("Default", nets["GND"].name)
        assertEquals("Default", nets[""].name)
    }

    @Test
    fun renameNetPathPrefixRetargetsAssignments() {
        val red = Color(1.0, 0.0, 0.0)
        val before = listOf("/Sheet1/CLK", "/Sheet1/DATA*", "/Sheet1/Sub/EN", "/Other/RST", "/Sheet10/BUS")
            .fold(classes(fast)) { sum, pattern -> sum.withPattern(pattern, "HighSpeed") }.copy(netColors = mapOf("/Sheet1/CLK" to red))
        assertTrue("HighSpeed" in NetClassFinder(before)["/Sheet1/CLK"])
        val after = before.withRenamedPath("/Sheet1/", "/Sheet2/")
        val nets = NetClassFinder(after)
        for (net in listOf("/Sheet2/CLK", "/Sheet2/DATA0", "/Sheet2/Sub/EN", "/Other/RST", "/Sheet10/BUS")) {
            assertTrue("HighSpeed" in nets[net], net)
        }
        assertFalse("HighSpeed" in nets["/Sheet1/CLK"])
        assertEquals(mapOf("/Sheet2/CLK" to red), after.netColors)
        assertEquals(before, before.withRenamedPath("/Nope/", "/Nada/"))
        assertEquals("/New", before.withRenamedNets(mapOf("/Other/RST" to "/New")).patterns[3].pattern)
    }

    @Test
    fun sharedParserRejectsMalformedBoundsWithoutExpansion() {
        val wrong =
            listOf("D[..2]", "D[1..]", "D[1..2", "D[1..999999999999999999999999999999]", "D[1..1]", "D 1[1..2]", "D[1..2]X", "D", "D{A}")
        for (text in wrong) assertNull(BusVector.parse(text), text)
    }

    @Test
    fun sharedParserExpandsLargestVectorIndex() {
        val bus = checkNotNull(BusVector.parse("D[${Long.MAX_VALUE - 1}..${Long.MAX_VALUE}]"))
        assertEquals(listOf("D${Long.MAX_VALUE - 1}", "D${Long.MAX_VALUE}"), bus.members.toList())
    }

    private fun members(text: String) = buildList { forEachBusMember(text) { add(it) } }

    @Test
    fun sharedParserPreservesPadding() = assertEquals(listOf("D01", "D02", "D03"), members("D[01..03]"))

    @Test
    fun busesSpellOutTheirNets() {
        assertEquals(listOf("D1", "D2", "D3"), members("D[3..1]"))
        assertEquals(listOf("D1+", "D2+"), members("D[1..2]+"))
        assertEquals(listOf("A1", "A2"), members("A_{[1..2]}"))
        assertEquals(listOf("~{D1}", "~{D2}"), members("~{D[1..2]}"))
        assertEquals(listOf("DP", "DN", "A0", "A1"), members("USB{DP DN, A[0..1]}"))
        assertEquals(listOf("A\\ B", "C"), members("{\"A B\" C}"))
        assertEquals(listOf("NET"), members("NET"))
    }

    @Test
    fun sharedParserGroupPrefixBoundaryUsesSourceSpelling() {
        assertEquals("I^{2}C\\ BUS".length, BusGroup.parse("I^{2}C\\ BUS{A}")?.nameEnd)
        assertEquals("I^{2}C BUS", BusGroup.parse("I^{2}C\\ BUS{A}")?.name)
        assertEquals(0, BusGroup.parse("{A}")?.nameEnd)
        assertNull(BusGroup.parse("G{A"))
    }

    @Test
    fun aBusIsInTheClassOfAllItsNets() {
        val nets = NetClassFinder(classes(power, fast).withPattern("D[0..2]", "Power").withPattern("D3", "HighSpeed"))
        assertEquals("Power,Default", nets["D[0..2]"].name)
        assertEquals("Default", nets["D[0..3]"].name)
    }

    @Test
    fun labelsNameClassesThatNeedNotExist() {
        val nets = NetClassFinder(classes(power).copy(labels = mapOf("N1" to setOf("Power", "Unknown"))))
        assertEquals("Power,Unknown,Default", nets["N1"].name)
    }

    /** A pattern is read as a regular expression as well, from the start of a name to its end. */
    @Test
    fun patternsAreWildcardsOrExpressions() {
        fun fits(pattern: String, net: String) = NetPattern(pattern, "").matches(net)
        assertTrue(fits("*", "") && fits("*", "A") && fits("A?C*", "ABCD") && fits("*_P", "/USB_P"))
        assertTrue(fits("/D[0-9]+", "/D12") && fits("A|B", "B") && fits("^CLK.*$", "CLK_A"))
        assertFalse(fits("A?C", "ABD") || fits("CLK", "CLK_A") || fits("CLK_*", "XCLK_A") || fits("D[0-9", "D1"))
        assertTrue(fits("D[0-9", "D[0-9") && fits("a(b", "a(b"))
    }

    @Test
    fun aPatternWithoutWildcardsNamesOneNet() {
        fun net(pattern: String) = NetPattern(pattern, "Power").net
        assertEquals(
            listOf("/SPI/SD0", "Net-(D1-A)", "+3.3V", "A*", null),
            listOf("/SPI/SD0", "Net-(D1-A)", "+3.3V", "A\\*", "A*").map(::net),
        )
        val names = mapOf("/A" to "/B?", "/C.1" to "/D")
        val moved = NetClasses(patterns = listOf("/A", "/C\\.1", "/A*").map { NetPattern(it, "Power") }).withRenamedNets(names)
        assertEquals(listOf("/B\\?", "/D", "/A*"), moved.patterns.map { it.pattern })
        assertEquals(listOf(true, false), listOf("/B?", "/BX").map(moved.patterns.first()::matches))
    }

    /** What a schematic and a board are compared by is asked for by several threads. */
    @Test
    fun servesManyThreadsAtOnce() {
        val classes = classes(power, fast).withPattern("P*", "Power").withPattern("*7", "HighSpeed")
        val names = List(NETS) { (if (it % 2 == 0) "P" else "N") + it }
        val alone = NetClassFinder(classes).let { finder -> names.map { finder[it].name } }
        repeat(ROUNDS) {
            val shared = NetClassFinder(classes)
            for (found in mapInParallel(ASKING) { names.map { shared[it].name } }) assertEquals(alone, found)
        }
    }

    private companion object {
        const val NETS = 2000
        const val ROUNDS = 20
        const val ASKING = 8
    }
}
