package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Footprint.Attribute
import dittotrace.board.FootprintVariant
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Net
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.editing.variantName
import dittotrace.expressions.Value
import dittotrace.model.LibraryId
import dittotrace.model.UuidPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BoardUpdateTest {
    private val divider = netlist(
        component("R1", 1, value = "10k") + component("R2", 2, value = "4k7", footprint = "TestLib:R_0805"),
        net("VIN", "R1.1") + net("OUT", "R1.2", "R2.1") + net("GND", "R2.2"),
    )

    @Test
    fun anEmptyBoardGetsAllParts() {
        val update = board("").updatedBy(divider)
        assertEquals(0, update.errorCount + update.warningCount)
        assertEquals(2, update.added.size)
        assertEquals(listOf("VIN", "OUT"), listOf("1", "2").map { update.board.netOf("R1", it) })
        assertEquals(listOf("OUT", "GND"), listOf("1", "2").map { update.board.netOf("R2", it) })
        val placed = update.board.footprint("R2")
        assertEquals("4k7", placed.value)
        assertEquals(LibraryId("TestLib", "R_0805"), placed.source)
        assertEquals(UuidPath.parse("/${id(2)}"), placed.origin.path)
        assertEquals(emptyList(), update.board.differencesFrom(divider))
        assertEquals(emptyList(), update.board.updatedBy(divider).notes)
    }

    @Test
    fun viaStitchingFollowsItsNet() {
        val stitching = """(generated (uuid "${id(
            9,
        )}") (type via_stitch) (name "a") (layer "F.Cu") (net_name "OLD") (members "${id(8)}"))"""
        val via = """(via (at 5 5) (size 0.6) (drill 0.3) (layers "F.Cu" "B.Cu") (free yes) (net "OLD") (uuid "${id(8)}"))"""
        val old = board(resistor("R1", "1" to "OLD", "2" to "OUT", symbol = 1) + via + stitching)
        val now = old.updatedBy(divider).board
        assertEquals("VIN", now.nets.name(now.all<Via>().single().net))
        assertEquals("VIN", (now.all<Generator>().single().values[Generator.NET] as Generator.Text).text)
    }

    @Test
    fun aPartKeepsItsPlaceWhenItIsRenamed() {
        val old = board(resistor("R7", "1" to "VIN", "2" to "OUT", symbol = 1))
        val bySymbol = old.updatedBy(divider).board
        assertEquals(old.footprint("R7").run { id to transform }, bySymbol.footprint("R1").run { id to transform })
        val byReference = old.updatedBy(divider, BoardUpdateOptions(matchesBySymbol = false)).board
        assertEquals(setOf("R1", "R2", "R7"), byReference.all<Footprint>().map { it.reference }.toSet())
    }

    @Test
    fun whatTheSchematicDoesNotHaveGoesWhenAsked() {
        val spare =
            board(
                resistor(
                    "R9",
                    "1" to "OLD",
                    symbol = 9,
                ) + resistor("H1", extra = "(attr board_only)") + resistor("R8", extra = "(locked yes)"),
            )
        assertEquals(5, spare.updatedBy(divider).board.all<Footprint>().size)
        val cleaned = spare.updatedBy(divider, BoardUpdateOptions(removesUnusedFootprints = true)).board
        assertEquals(setOf("R1", "R2", "H1", "R8"), cleaned.all<Footprint>().map { it.reference }.toSet())
        val strict = spare.updatedBy(divider, BoardUpdateOptions(removesUnusedFootprints = true, changesLockedFootprints = true)).board
        assertEquals(setOf("R1", "R2", "H1"), strict.all<Footprint>().map { it.reference }.toSet())
    }

    @Test
    fun aFootprintThatNoLibraryHasIsAnError() {
        val update = board("").updatedBy(netlist(component("R1", 1, footprint = "TestLib:None")))
        assertEquals(1, update.errorCount)
        assertEquals(0, update.board.all<Footprint>().size)
    }

    private val placed = board(resistor("R1", "1" to "", "2" to "", symbol = 1))

    @Test
    fun aFootprintIsExchangedOnlyWhenAsked() {
        val asked = netlist(component("R1", 1, footprint = "TestLib:R_0805"))
        for (matchesBySymbol in listOf(false, true)) {
            val options = BoardUpdateOptions(matchesBySymbol, exchangesFootprints = false)
            val kept = board(resistor("R1", "1" to "", "2" to "", symbol = if (matchesBySymbol) 1 else 5)).updatedBy(asked, options)
            assertEquals(0, kept.errorCount + kept.added.size)
            val footprint = kept.board.all<Footprint>().single()
            assertEquals(LibraryId("TestLib", "R_0603"), footprint.source)
            assertEquals(UuidPath.parse("/${id(1)}"), footprint.origin.path)
            assertFalse(Attribute.NOT_FITTED in footprint)
        }
        val exchanged = placed.updatedBy(asked).board.all<Footprint>().single()
        assertEquals(LibraryId("TestLib", "R_0805"), exchanged.source)
        assertEquals(placed.footprint("R1").run { id to transform }, exchanged.run { id to transform })
    }

    /** Schematics of before version 6 name a footprint without its library. */
    @Test
    fun aFootprintNamedWithoutItsLibraryIsThatOfAnyLibrary() {
        fun isSame(board: String, wanted: String) =
            isSameFootprint(checkNotNull(LibraryId.parse(board)), checkNotNull(LibraryId.parse(wanted)))
        assertTrue(isSame("my_footprints:0603", "0603"))
        assertFalse(isSame("my_footprints:0603", "0805"))
        assertTrue(isSame("my_footprints:0603", "my_footprints:0603"))
        assertFalse(isSame("my_footprints:0603", "others:0603"))
    }

    private fun variants(vararg texts: String) = "(variants ${texts.joinToString("")})"

    @Test
    fun aVariantWithItsOwnFootprintGetsASecondOne() {
        val alternative = variants("""(variant (name "Alt") (fields (field (name "Footprint") "TestLib:R_1206")))""")
        val update = placed.updatedBy(netlist(component("R1", 1, extra = alternative)))
        val (base, other) = update.board.all<Footprint>().sortedBy { it.source.name }
        assertEquals(listOf("R_0603", "R_1206"), listOf(base.source.name, other.source.name))
        assertFalse(Attribute.NOT_FITTED in base)
        assertTrue(Attribute.NOT_FITTED in base.inVariant("Alt"))
        assertTrue(Attribute.NOT_FITTED in other)
        assertFalse(Attribute.NOT_FITTED in other.inVariant("Alt"))
    }

    @Test
    fun variantsAreTakenOver() {
        val production = """(variant (name "Production") (property (name "dnp") (value "1")) (fields (field (name "Value") "22k")))"""
        val old = placed.edited {
            val footprint = placed.footprint("R1")
            set(placed.handles.getValue(footprint.id), footprint.copy(variants = mapOf("Debug" to FootprintVariant(isNotInBom = true))))
        }
        val some = old.updatedBy(netlist(component("R1", 1, extra = variants(production)), rest = REGISTER)).board
        assertEquals(setOf("Production"), some.footprint("R1").variants.keys)
        assertEquals("Production", some.variantName("production"))
        val inVariant = some.footprint("R1").inVariant("Production")
        assertEquals("22k", inVariant.value)
        assertTrue(Attribute.NOT_FITTED in inVariant)
        assertEquals("1k", some.footprint("R1").value)
        assertEquals(emptyMap(), some.updatedBy(netlist(component("R1", 1))).board.footprint("R1").variants)
    }

    @Test
    fun padsTakeTheirPinOutOfAStack() {
        fun nets(number: String, net: String) = netlist(component("R1", 1), net(net, "R1.$number"))
        for ((stack, pads) in listOf(
            "[8,9,10]" to listOf("8", "9", "10"),
            "[1-4]" to listOf("1", "2", "3", "4"),
            "[1,3,5-7]" to listOf("1", "3", "5", "6", "7"),
        )) {
            val board = board(resistor("R1", *(pads + "99").map { it to "" }.toTypedArray(), symbol = 1))
            val updated = board.updatedBy(nets(stack, "Net1")).board
            assertEquals(pads.map { "Net1" }, pads.map { updated.netOf("R1", it) }, stack)
            assertEquals("", updated.netOf("R1", "99"))
        }
    }

    @Test
    fun aPadPrefersANetWithANameOfItsOwn() {
        val generated = net("Net-(R1-Pad1)", "R1.1")
        val named = net("VCC", "R1.[1,2]")
        for (nets in listOf(generated + named, named + generated)) {
            assertEquals("VCC", placed.updatedBy(netlist(component("R1", 1), nets)).board.netOf("R1", "1"))
        }
    }

    private fun group(name: String, number: Int, vararg members: Int, sheet: String = "") =
        "(group (name \"$name\") (uuid \"$sheet/${id(number)}\") (members ${members.joinToString("") {
            "(member (uuid \"$sheet/${id(it)}\"))"
        }}))"

    private val grouping = BoardUpdateOptions(updatesGroups = true)

    @Test
    fun groupsAreTakenOverWithinEachOther() {
        val parts = component("R1", 1) + component("R2", 2)
        fun groups(vararg groups: String) = netlist(parts, rest = "(groups ${groups.joinToString("")})")
        val top = group("TOP", 12, 11)
        val outer = group("OUTER", 11, 10, 2)
        val inner = group("INNER", 10, 1)
        val board = board("").updatedBy(groups(top, outer, inner), grouping).board
        fun members(board: Board, name: String) = board.all<Group>().single { it.name == name }.members.toSet()
        assertEquals(setOf(uuid(11)), members(board, "TOP"))
        assertEquals(setOf(uuid(10), board.footprint("R2").id), members(board, "OUTER"))
        assertEquals(setOf(board.footprint("R1").id), members(board, "INNER"))
        assertEquals(board.all<Group>(), board.updatedBy(groups(top, outer, inner), grouping).board.all<Group>())

        val apart = board.updatedBy(groups(top, group("OUTER", 11, 2), inner), grouping).board
        assertEquals(setOf(board.footprint("R2").id), members(apart, "OUTER"))
        assertEquals(setOf(board.footprint("R1").id), members(apart, "INNER"))
        assertEquals(0, board("").updatedBy(groups(top, outer, inner)).board.all<Group>().size)
    }

    @Test
    fun eachUseOfASheetHasItsOwnGroup() {
        val (first, second) = listOf("/${id(101)}", "/${id(102)}")
        val parts = component("R1", 1, sheet = first) + component("R2", 1, sheet = second)
        val groups = "(groups ${group("G", 10, 1, sheet = first)} ${group("G", 10, 1, sheet = second)})"
        val board = board("").updatedBy(netlist(parts, rest = groups), grouping).board
        val made = board.all<Group>()
        assertEquals(setOf(listOf(board.footprint("R1").id), listOf(board.footprint("R2").id)), made.map { it.members }.toSet())
        assertNotEquals(made[0].id, made[1].id)
        val again = board("").updatedBy(netlist(parts, rest = groups), grouping).board.all<Group>()
        assertEquals(made.map { it.id }.toSet(), again.map { it.id }.toSet())
    }

    private companion object {
        const val REGISTER = """(variants (variant (name "Production") (description "Made in numbers")))"""
    }

    @Test
    fun aNetThatOnlyTracksAreOnIsKept() {
        val track = """(segment (start 0 0) (end 5 0) (width 0.2) (layer "F.Cu") (net "SPARE") (uuid "${id(8)}"))"""
        val now = board(track).updatedBy(divider).board
        assertEquals("SPARE", now.nets.name(now.all<TrackSegment>().single().net))
    }

    @Test
    fun aFieldInCapitalsKeepsItsName() {
        val fields = """(description "of the symbol") (fields (field (name "DESCRIPTION") "of the user"))"""
        val part = board("").updatedBy(netlist(component("R1", 1, extra = fields))).board.footprint("R1")
        assertEquals("of the user", part.fields.single { it.name == "DESCRIPTION" }.value)
        assertEquals("of the symbol", part.fields.single { it.name == "Description" }.value)
        assertTrue(part.fields.none { it.name == "DESCRIPTION_1" })
    }

    @Test
    fun anEmptyFieldThatTheBoardLacksIsNoChange() {
        val empty = netlist(component("R1", 1, extra = """(fields (field (name "Maker")))"""))
        val notes = board("").updatedBy(netlist(component("R1", 1))).board.updatedBy(empty).notes
        assertTrue(notes.none { "Maker" in it.text })
    }

    @Test
    fun twoPartsOfOneReferenceBothGetTheirNets() {
        val twins = netlist(component("R1", 1) + component("R1", 2), net("IN", "R1.1") + net("OUT", "R1.2"))
        val parts = board("").updatedBy(twins).board.let { now ->
            now.all<Footprint>().map { it.pads.map { pad -> now.nets.name(pad.net) } }
        }
        assertEquals(listOf(listOf("IN", "OUT"), listOf("IN", "OUT")), parts)
    }
}
