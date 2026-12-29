package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Zone
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.Netlist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What an update must not leave behind: things that nothing in the schematic stands for, or that lead to what is gone. */
class NoOrphansTest {
    private val options = BoardUpdateOptions(removesUnusedFootprints = true)

    private fun Board.after(netlist: Netlist): Board = updatedBy(netlist, options).board

    private fun area(net: String) =
        """(zone (net "$net") (layer "F.Cu") (uuid "${id(50)}") (connect_pads (clearance 0.1)) (min_thickness 0.1)
        (fill yes) (polygon (pts (xy 0 0) (xy 9 0) (xy 9 9) (xy 0 9))))"""

    private val Board.areaNet: String get() = nets.name(all<Zone>().single().net)

    private val two = component("R1", 1) + component("R2", 2)

    @Test
    fun anAreaFollowsItsNetToAnyName() {
        val old = board(resistor("R1", "1" to "GND", symbol = 1) + resistor("R2", "1" to "GND", symbol = 2) + area("GND"))
        for (name in listOf("GN", "GND2", "EARTH")) {
            val now = old.after(netlist(two, net(name, "R1.1", "R2.1")))
            assertEquals(name, now.areaNet)
            assertEquals("GND", now.after(netlist(two, net("GND", "R1.1", "R2.1"))).areaNet)
        }
    }

    @Test
    fun netsThatTakeEachOthersNamesTakeTheirAreasAlong() {
        fun parts(a: String, b: String) = listOf(1 to a, 2 to a, 3 to b, 4 to b)
        val old = board(parts("A", "B").joinToString("") { (i, net) -> resistor("R$i", "1" to net, symbol = i) } + area("A"))
        val all = (1..4).joinToString("") { component("R$it", it) }
        assertEquals("B", old.after(netlist(all, net("B", "R1.1", "R2.1") + net("A", "R3.1", "R4.1"))).areaNet)
        assertEquals("C", old.after(netlist(all, net("C", "R1.1", "R2.1") + net("A", "R3.1", "R4.1"))).areaNet)
        // One pin that goes elsewhere takes no area with it.
        assertEquals("A", old.after(netlist(all, net("A", "R1.1") + net("B", "R2.1", "R3.1", "R4.1"))).areaNet)
    }

    @Test
    fun groupsDoNotHoldPartsThatAreGone() {
        val parts = board((1..3).joinToString("") { resistor("R$it", "1" to "", symbol = it) })
        val ids = parts.all<Footprint>().map { it.id }.toList()
        val old = parts.edited {
            add(Group(Uuid.random(), "Pair", ids.take(2)))
        }.edited { add(Group(Uuid.random(), "One", ids.takeLast(1))) }
        val now = old.after(netlist(component("R1", 1)))
        assertEquals(listOf("Pair" to listOf(now.footprint("R1").id)), now.all<Group>().map { it.name to it.members }.toList())
    }

    @Test
    fun aPartThatStaysIsKnownWhenItsSymbolComesBack() {
        val old = board(resistor("R1", "1" to "", symbol = 1, extra = "(locked yes)") + resistor("R2", "1" to "", symbol = 2))
        for (without in listOf(old.after(netlist()), old.updatedBy(netlist()).board)) {
            assertEquals("/${id(1)}", "${without.footprint("R1").origin.path}")
            assertEquals(1, without.after(netlist(component("R1", 1))).all<Footprint>().count { it.reference == "R1" })
        }
    }

    @Test
    fun aPartOnAnotherSheetIsStillTheSame() {
        val sheet = "/${id(101)}"
        val old = board(resistor("R1", "1" to "A", symbol = 1))
        val now = old.updatedBy(netlist(component("R7", 1, sheet = sheet), net("A", "R7.1")), options)
        assertEquals(old.footprint("R1").run { id to transform }, now.board.footprint("R7").run { id to transform })
        assertEquals(UuidPath.parse("$sheet/${id(1)}"), now.board.footprint("R7").origin.path)
        assertTrue(now.notes.none { it.change?.kind in setOf(ChangeId.Kind.ADD_PART, ChangeId.Kind.REMOVE_PART) })
        assertEquals(emptyList(), old.lacking(netlist(component("R7", 1, sheet = sheet))).map { it.reference })
        assertEquals(listOf("R2"), old.lacking(netlist(component("R7", 1, sheet = sheet) + component("R2", 2))).map { it.reference })
    }

    /** A sheet that is shown twice has the same symbols in both places, and only the names tell them apart. */
    @Test
    fun ofSeveralPlacesOfOneSymbolTheNameDecides() {
        fun at(sheet: Int) = "/${id(sheet)}"
        val old = board("").after(netlist(component("R1", 1, sheet = at(101)) + component("R2", 1, sheet = at(102))))
        val places = listOf("R1", "R2").associateWith { old.footprint(it).id }
        val moved = old.after(netlist(component("R2", 1, sheet = at(103)) + component("R1", 1, sheet = at(104))))
        assertEquals(places, listOf("R1", "R2").associateWith { moved.footprint(it).id })
        val other = old.updatedBy(netlist(component("R5", 1, sheet = at(103)) + component("R6", 1, sheet = at(104))), options)
        val kinds = other.notes.changes().map { it.id.kind }
        assertEquals(listOf(2, 2), listOf(ChangeId.Kind.ADD_PART, ChangeId.Kind.REMOVE_PART).map { kind -> kinds.count { it == kind } })
    }

    @Test
    fun aNewFootprintKeepsTheFieldsOfItsPart() {
        val field = """(property "Shop" "C123" (at 0 0 0) (layer "F.Fab"))"""
        val old = board(resistor("R1", "1" to "", symbol = 1, extra = field))
        val update = old.updatedBy(netlist(component("R1", 1, footprint = "TestLib:R_0805")), options)
        assertEquals("C123", update.board.footprint("R1").field("Shop")?.value)
        assertEquals(setOf(ChangeId.Kind.FOOTPRINT), update.notes.changes().map { it.id.kind }.toSet() - ChangeId.Kind.OTHER)
    }
}
