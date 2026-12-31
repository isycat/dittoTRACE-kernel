package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.NetItem
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.model.Severity
import dittotrace.netlist.Netlist
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where tracks, vias and areas are after the nets of a schematic have changed. */
class CopperUpdateTest {
    /** A part in a row of them, 10 mm from the next, with a pad 1. */
    private fun part(n: Int, net: String) = resistor("R$n", "1" to net, symbol = n).replace("(at 100 100)", "(at ${n * 10} 0)")

    private fun track(from: Double, to: Double, net: String, id: Int) =
        """(segment (start $from 0) (end $to 0) (width 0.2) (layer "F.Cu") (net "$net") (uuid "${id(id)}"))"""

    private fun via(at: Double, net: String, id: Int) =
        """(via (at $at 5) (size 0.6) (drill 0.3) (layers "F.Cu" "B.Cu") (net "$net") (uuid "${id(id)}"))"""

    /** An area with a fill from [from] to [to]. */
    private fun area(from: Int, to: Int, net: String, id: Int): String {
        val points = "(xy $from -3) (xy $to -3) (xy $to 3) (xy $from 3)"
        return """(zone (net "$net") (layer "F.Cu") (uuid "${id(id)}") (connect_pads yes (clearance 0.1)) (min_thickness 0.1) (fill yes)
            (polygon (pts $points)) (filled_polygon (layer "F.Cu") (pts $points)))"""
    }

    private val parts = (1..4).joinToString("") { component("R$it", it) }

    private fun nets(vararg nets: Pair<String, String>) = netlist(
        parts,
        nets.joinToString("") { (name, pins) ->
            net(name, *pins.map { "R$it.1" }.toTypedArray())
        },
    )

    private fun Board.netsOfCopper(): Map<Int, String> {
        val nets = HashMap<Int, String>()
        fun note(id: Any, net: Int) = nets.set("$id".takeLast(3).toInt(), this.nets.name(net))
        all<TrackSegment>().forEach { note(it.id, it.net) }
        all<Via>().forEach { note(it.id, it.net) }
        all<Zone>().forEach { note(it.id, it.net) }
        return nets
    }

    private fun Board.after(netlist: Netlist) = updatedBy(netlist)

    private val BoardUpdate.warnings get() = notes.filter { it.severity == Severity.WARNING }.map { it.text }

    /** R1 and R2 on CLM9, R3 and R4 on CLM12, each with a track between them, and CLM9 with a via and an area that no pad is in. */
    private val old = board(
        part(1, "CLM9") + part(2, "CLM9") + part(3, "CLM12") + part(4, "CLM12") + track(10.0, 20.0, "CLM9", 101) +
            track(30.0, 40.0, "CLM12", 102) + via(12.0, "CLM9", 103) + area(60, 70, "CLM9", 104),
    )

    @Test
    fun aNameThatIsUsedAgainDoesNotTakeTheOldCopper() {
        val open = arrayOf("unconnected-(R1-Pad1)" to "1", "unconnected-(R2-Pad1)" to "2")
        val once = old.after(nets("CLM9" to "34", *open))
        assertEquals(mapOf(101 to "CLM9", 102 to "CLM12", 103 to "CLM9", 104 to "CLM9"), once.board.netsOfCopper())
        assertEquals(listOf(QuestionId(QuestionId.Kind.COPPER_LEFT, "CLM9")), once.open.map { it.id })
        assertEquals("CLM12", once.board.netOf("R3", "1"), "The name is not free while the old copper is there")
        assertTrue(once.warnings.any { "CLM9" in it && "Tracks: 1, vias: 1, areas: 1" in it }, "${once.warnings}")
        assertTrue(once.warnings.any { "called CLM9 has to wait" in it }, "${once.warnings}")
        // The same with an update after each step.
        val twice = old.after(nets("CLM12" to "34", *open)).board.after(nets("CLM9" to "34", *open)).board
        assertEquals(once.board.netsOfCopper(), twice.netsOfCopper())
        // Once the old copper is gone, the name is free.
        val gone = twice.edited {
            twice.items.forEach { handle, item -> if (item is NetItem && twice.nets.name(item.net) == "CLM9") remove(handle) }
        }
        assertEquals(mapOf(102 to "CLM9"), gone.after(nets("CLM9" to "34", *open)).board.netsOfCopper())
    }

    @Test
    fun wiresThatAreDrawnAgainFindTheirOldCopper() {
        val open = (1..2).map { "unconnected-(R$it-Pad1)" to "$it" }.toTypedArray()
        val without = old.after(nets("CLM12" to "34", *open)).board
        assertEquals(old.netsOfCopper(), without.netsOfCopper())
        for (name in listOf("CLM9", "OTHER")) {
            val again = without.after(nets("CLM12" to "34", name to "12"))
            assertEquals(mapOf(101 to name, 102 to "CLM12", 103 to name, 104 to name), again.board.netsOfCopper())
            assertEquals(emptyList(), again.warnings)
        }
    }

    @Test
    fun aTrackFromAnOpenPinGoesAlongWithIt() {
        val open = "unconnected-(R1-Pad1)"
        val stub = board(part(1, open) + part(2, "A") + part(3, "A") + track(10.0, 13.0, open, 101))
        for (now in listOf(nets("A" to "123"), nets("B" to "12", "A" to "3"))) {
            val update = stub.after(now)
            assertEquals(mapOf(101 to update.board.netOf("R1", "1")), update.board.netsOfCopper())
            assertEquals(emptyList(), update.warnings.filter { "R4" !in it })
        }
        // Once the part at the other end is gone, the net is no more than an open pin.
        val pair = board(part(1, "Net-(R2-Pad1)") + part(2, "Net-(R2-Pad1)") + track(10.0, 20.0, "Net-(R2-Pad1)", 101))
        val alone = netlist(component("R1", 1), net(open, "R1.1"))
        val update = pair.updatedBy(alone, BoardUpdateOptions(removesUnusedFootprints = true))
        assertEquals(mapOf(101 to open), update.board.netsOfCopper())
        assertEquals(emptyList(), update.board.after(alone).notes.changes())
    }

    @Test
    fun copperStaysWithPinsThroughEveryRenaming() {
        for ((a, b) in listOf("CLM12" to "CLM9", "X" to "CLM9", "CLM12" to "Y", "X" to "Y", "CLM9" to "CLM12")) {
            val update = old.after(nets(a to "12", b to "34"))
            assertEquals(mapOf(101 to a, 102 to b, 103 to a, 104 to a), update.board.netsOfCopper())
            assertEquals(listOf(a, b), listOf("R1", "R4").map { update.board.netOf(it, "1") })
            assertEquals(emptyList(), update.warnings)
            assertEquals(emptyList(), update.board.after(nets(a to "12", b to "34")).notes.changes())
        }
    }

    @Test
    fun joinedNetsBringTheirCopperTogetherAndPartAgainByTheirPads() {
        val filled = board(
            part(1, "A") + part(2, "A") + part(3, "B") + part(4, "B") + track(10.0, 20.0, "A", 101) + area(25, 45, "B", 102) +
                via(12.0, "A", 103),
        )
        val one = filled.after(nets("A" to "1234")).board
        assertEquals(setOf("A"), one.netsOfCopper().values.toSet())
        // An area goes with the pads that it reaches. The loose via stays, and nobody can say where it was.
        val two = one.after(nets("A" to "12", "B" to "34"))
        assertEquals(mapOf(101 to "A", 102 to "B", 103 to "A"), two.board.netsOfCopper())
    }

    @Test
    fun aTrackIntoAPinThatWasTakenOffIsTold() {
        val row =
            board(part(1, "A") + part(2, "A") + part(3, "A") + part(4, "B") + track(10.0, 20.0, "A", 101) + track(20.0, 30.0, "A", 102))
        for ((now, words) in listOf(
            nets("A" to "12", "unconnected-(R3-Pad1)" to "3", "B" to "4") to "unconnected-",
            nets("A" to "12", "B" to "34") to "(B)",
        )) {
            val update = row.after(now)
            assertEquals(mapOf(101 to "A", 102 to "A"), update.board.netsOfCopper())
            assertTrue(update.warnings.single().let { "still join" in it && words in it }, "${update.warnings}")
        }
        // A stub that only the pin holds goes with it.
        val stub = board(part(1, "A") + part(2, "A") + part(3, "A") + part(4, "B") + track(30.0, 33.0, "A", 101))
        assertEquals(mapOf(101 to "B"), stub.after(nets("A" to "12", "B" to "34")).board.netsOfCopper())
    }

    @Test
    fun areasOfASplitNetGoWithTheirPads() {
        val all = part(1, "GND") + part(2, "GND") + part(3, "GND") + part(4, "GND")
        val split = nets("GND" to "12", "AGND" to "34")
        assertEquals(
            mapOf(101 to "GND", 102 to "AGND"),
            board(all + area(5, 25, "GND", 101) + area(25, 45, "GND", 102)).after(split).board.netsOfCopper(),
        )
        val over = board(all + area(5, 45, "GND", 101)).after(split)
        assertEquals(mapOf(101 to "GND"), over.board.netsOfCopper())
        // Most pads went and the name stayed: only a person can say which it is, and what no pad holds stays.
        val most = board(all + area(60, 70, "GND", 101)).after(nets("GND" to "1", "AGND" to "234"))
        assertEquals(mapOf(101 to "GND"), most.board.netsOfCopper())
        assertTrue(most.warnings.any { "GND" in it }, "${most.warnings}")
    }

    /** Whatever the nets become, copper ends up only on the nets of the pads it was with, and a second update has nothing to do. */
    @Test
    fun copperIsNeverOnANetThatNoneOfItsPadsAreOn() {
        val random = Random(4)
        val names = listOf("A", "B", "C", "D")
        repeat(300) {
            val before = List(4) { names[random.nextInt(3)] }
            val was = board(
                (1..4).joinToString("") { part(it, before[it - 1]) } +
                    (1..4).joinToString("") {
                        track(it * 10.0, it * 10.0 + 3, before[it - 1], 100 + it) +
                            via(it * 10.0 + 5, before[it - 1], 200 + it)
                    },
            )
            val after = List(4) { names[random.nextInt(4)] }
            val design =
                nets(*after.indices.groupBy { after[it] }.map { (name, at) -> name to at.joinToString("") { "${it + 1}" } }.toTypedArray())
            val update = was.after(design)
            val copper = update.board.netsOfCopper()
            for (i in 1..4) {
                assertEquals(update.board.netOf("R$i", "1"), copper[100 + i], "$before $after")
                val ofNet = (1..4).filter { before[it - 1] == before[i - 1] }.map { update.board.netOf("R$it", "1") }
                val isLeft = update.warnings.any { "Net ${copper[200 + i]} is no longer" in it }
                assertTrue(copper[200 + i] in ofNet || isLeft, "$before $after: a via went to ${copper[200 + i]}")
            }
            val again = update.board.after(design)
            assertEquals(update.board.netsOfCopper(), again.board.netsOfCopper(), "$before $after")
            assertEquals(emptyList(), again.notes.changes(), "$before $after")
        }
    }
}
