package dittotrace.board.checks

import dittotrace.board.lengths.NetList
import dittotrace.board.lengths.equalNets
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.EqualLengthRules
import dittotrace.board.rules.RuleBook
import dittotrace.nets.EqualLengths
import dittotrace.nets.EqualLengths.Limit
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Net classes that ask for equal lengths. */
class EqualLengthsTest {
    private val equal = EqualLengths(Limit(500_000, 3_000_000, isOn = true))

    /** Two pads that are [to] apart, and a track between them as far as [routed]. */
    private fun wire(net: String, at: Int, to: Double, routed: Double = to) = """(footprint "$net" (layer "F.Cu") (at 0 $at)
        (pad "1" smd rect (at 0 0) (size 0.4 0.4) (layers "F.Cu") (net "$net"))
        (pad "2" smd rect (at $to 0) (size 0.4 0.4) (layers "F.Cu") (net "$net")))
        (segment (start 0 $at) (end $routed $at) (width 0.2) (layer "F.Cu") (net "$net"))"""

    private fun classes(equal: EqualLengths, vararg others: NetPattern) = NetClasses(
        classes = listOf(NetClass("QSPI", 1, equalLengths = equal), NetClass("Power", 0)).associateBy { it.name },
        patterns = listOf(NetPattern("Q*", "QSPI")) + others,
    )

    private fun RuleBook.nets() = facts.board.nets.table.items.map { it.name }.filter { it.isNotEmpty() }

    private fun RuleBook.namesAt(fault: Violation) = fault.items.map { facts.netName(assertNotNull(facts.view[it]).net) }

    @Test
    fun allNetsOfAClassAreOneFault() {
        val items = wire("Q0", 0, 14.2) + wire("Q1", 5, 12.4) + wire("Q2", 10, 13.9) + wire("X", 15, 3.0)
        val book = book(items, classes = classes(equal))
        val fault = book.faults(BoardCheck.SKEW).single()
        assertEquals("Skew between tracks out of range (netclass 'QSPI' max skew 0.5000 mm; actual 1.8000 mm)", fault.text)
        assertEquals("QSPI", fault.rule?.equalClass)
        val unequal = assertNotNull(fault.unequal)
        assertEquals(listOf("QSPI", "Q0", "Q1"), listOf(unequal.group, unequal.longest.name, unequal.shortest.name))
        assertEquals(1.8e6, unequal.apart, 1.0)
        assertEquals(listOf("Q1", "Q0"), book.namesAt(fault))
        val group = NetList(book.facts, book.settings).equalNets(book.facts).single()
        assertEquals(1.8e6, group.apart, 1.0)
        assertEquals(1.3e6, group.shortageOf(group.nets[1]), 1.0)
        assertFalse(group.areEqual)
        assertEquals(emptyList(), book(items, classes = classes(EqualLengths.NONE)).faults(BoardCheck.SKEW))
    }

    @Test
    fun whatIsNotRoutedIsNotCompared() {
        val book = book(wire("Q0", 0, 14.2) + wire("Q1", 5, 14.0, routed = 3.0), classes = classes(equal))
        assertEquals(emptyList(), book.faults(BoardCheck.SKEW))
        assertNull(NetList(book.facts, book.settings).equalNets(book.facts).single().nets[1].amount)
    }

    @Test
    fun aNetGoesByItsFirstClass() {
        val items = wire("Q0", 0, 14.2) + wire("Q1", 5, 12.4)
        fun faults(vararg others: NetPattern) = book(items, classes = classes(equal, *others)).faults(BoardCheck.SKEW).size
        assertEquals(0, faults(NetPattern("Q1", "Power")))
        // One that comes after makes no difference, though such nets have another set of classes than the rest.
        val also = classes(equal, NetPattern("Q1", "Fast")).let { it.copy(classes = it.classes + ("Fast" to NetClass("Fast", 5))) }
        assertEquals(1, book(items, classes = also).faults(BoardCheck.SKEW).size)
    }

    @Test
    fun pairsAndTheWholeClassAreAskedApart() {
        val items = wire("QA_P", 0, 14.0) + wire("QA_N", 5, 13.8) + wire("QB_P", 10, 12.0) + wire("QB_N", 15, 12.05)
        fun texts(equal: EqualLengths) = book(items, classes = classes(equal)).let { book ->
            book.faults(BoardCheck.SKEW).map { book.namesAt(it).toSet() }.toSet()
        }
        val pairs = EqualLengths(inPairs = Limit(100_000, 0, isOn = true))
        assertEquals(setOf(setOf("QA_P", "QA_N")), texts(pairs))
        val both = pairs.copy(all = equal.all)
        assertEquals(setOf(setOf("QA_P", "QA_N"), setOf("QA_P", "QB_P")), texts(both))
        // KiCad finds the same faults by the rules that are written for it, though it names each net that is too short.
        val written = assertNotNull(EqualLengthRules(classes(both), book(items).nets()).addedTo(null)).removePrefix("(version 1)")
        val kicad = book(items, classes = classes(EqualLengths.NONE), rules = written)
        val short = kicad.faults(BoardCheck.SKEW).map { kicad.namesAt(it).single() }.sorted()
        assertEquals(listOf("QA_N", "QB_N", "QB_P"), short)
    }

    @Test
    fun aNetCountsWithWhatComesAfterItsResistor() {
        val chain = """(net_chains (net_chain (name "Q0") (members (net "Q0") (net "Q0_R"))
            (terminal_pad "00000000-0000-4000-8000-000000000001") (terminal_pad "00000000-0000-4000-8000-000000000002")))"""
        val parts = """(footprint "C" (layer "F.Cu") (at 0 0)
            (pad "1" smd rect (at 0 0) (size 0.4 0.4) (layers "F.Cu") (net "Q0") (uuid "00000000-0000-4000-8000-000000000001")))
            (footprint "R" (layer "F.Cu") (at 0 0)
            (pad "1" smd rect (at 6 0) (size 0.4 0.4) (layers "F.Cu") (net "Q0"))
            (pad "2" smd rect (at 7 0) (size 0.4 0.4) (layers "F.Cu") (net "Q0_R")))
            (footprint "D" (layer "F.Cu") (at 0 0)
            (pad "1" smd rect (at 14 0) (size 0.4 0.4) (layers "F.Cu") (net "Q0_R") (uuid "00000000-0000-4000-8000-000000000002")))
            (segment (start 0 0) (end 6 0) (width 0.2) (layer "F.Cu") (net "Q0"))
            (segment (start 7 0) (end 14 0) (width 0.2) (layer "F.Cu") (net "Q0_R"))"""
        fun book(equal: EqualLengths) = book(parts + wire("Q1", 5, 14.0) + chain, classes = classes(equal))
        assertEquals(emptyList(), book(equal).faults(BoardCheck.SKEW).map { it.text })
        assertEquals(1, book(equal.copy(followsChains = false)).faults(BoardCheck.SKEW).size)
        val routes = book(equal).limitedRoutes()
        assertEquals(
            listOf("6 5 6", "7 6 7", "14 13 14"),
            routes.map {
                "${it.amount.toMm()} ${it.least.toMm()} ${it.most.toMm()}"
            }.sortedBy { it.length },
        )
    }

    private fun Double.toMm() = (this / MM).toInt()
}
