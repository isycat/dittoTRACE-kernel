package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.sync.ChangeId.Kind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SingleChangesTest {
    private val design = netlist(
        component("R1", 1, value = "10k", extra = "(fields (field (name \"MPN\") \"RC0603\"))") +
            component("R2", 2, value = "4k7", footprint = "TestLib:R_0805") + component("R3", 3),
        net("VIN", "R1.1", "R3.1") + net("OUT", "R1.2", "R2.1") + net("GND", "R2.2", "R3.2"),
    )

    /** R1 has another value and lacks a field, R2 another reference and footprint, GND is still called VSS, R3 is missing and R9 too much. */
    private val old = board(
        resistor("R1", "1" to "VIN", "2" to "", symbol = 1) + resistor("R7", "1" to "OUT", "2" to "VSS", symbol = 2, value = "4k7") +
            resistor("R9", "1" to "VIN", "2" to "VSS", symbol = 9),
    )
    private val options = BoardUpdateOptions(removesUnusedFootprints = true)

    private fun Board.after(chosen: (ChangeId) -> Boolean = { true }): BoardUpdate =
        updated(design, DEFAULT_LIBRARY, options, Random(1), chosen = chosen)

    private fun Board.state(): Map<String, List<String>> = all<Footprint>().associate { footprint ->
        footprint.reference to listOf(footprint.value, "${footprint.source}", footprint.field("MPN")?.value.orEmpty()) +
            footprint.pads.map { nets.name(it.net) }
    }

    private val changes = old.after().notes.changes()

    @Test
    fun eachChangeIsListedOnce() {
        val kinds = changes.map { it.id.kind }.filter { it != Kind.OTHER }
        assertEquals(
            listOf(
                Kind.ADD_PART,
                Kind.REMOVE_PART,
                Kind.FOOTPRINT,
                Kind.REFERENCE,
                Kind.VALUE,
                Kind.FIELD,
                Kind.NET,
                Kind.NET,
            ).groupingBy { it }.eachCount(),
            kinds.groupingBy { it }.eachCount(),
        )
        assertTrue(changes.single { it.id.kind == Kind.ADD_PART }.texts.any { it == "Connected R3 pin 2 to GND." })
        assertEquals(changes.map { it.id }.toSet(), old.after().notes.changes().map { it.id }.toSet())
    }

    @Test
    fun nothingChosenLeavesTheBoardAsItIs() {
        val update = old.after { false }
        assertEquals(old.state(), update.board.state())
        assertEquals(emptyList(), update.notes.changes())
    }

    @Test
    fun onlyWhatIsChosenIsDone() {
        val value = old.after { it.kind == Kind.VALUE }.board.state()
        assertEquals("10k", value.getValue("R1")[0])
        assertEquals(old.state() - "R1", value - "R1")
        val net = old.after { it == ChangeId(Kind.NET, "VSS", "GND") }.board.state()
        assertEquals("GND", net.getValue("R7").last())
        assertEquals("GND", net.getValue("R9").last(), "A part that stays without a symbol follows its net")
        assertEquals(old.state() - "R7" - "R9", net - "R7" - "R9")
        val added = old.after { it.kind == Kind.ADD_PART }.board.state()
        assertEquals(listOf("1k", "TestLib:R_0603", "", "VIN", "VSS"), added.getValue("R3"), "GND is still called VSS here")
        assertEquals(old.state(), added - "R3")
    }

    @Test
    fun allChangesOneByOneMakeTheWholeUpdate() {
        for (order in 0 until 5) {
            var board = old
            for (change in changes.shuffled(Random(order))) board = board.after { it == change.id }.board
            assertEquals(old.after().board.state(), board.state())
            assertEquals(emptyList(), board.after().notes.changes())
        }
    }
}
