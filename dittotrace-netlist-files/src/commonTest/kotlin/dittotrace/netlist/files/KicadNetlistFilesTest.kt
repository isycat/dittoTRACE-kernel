package dittotrace.netlist.files

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.PartPad
import dittotrace.netlist.netlist
import dittotrace.netlist.partsById
import dittotrace.schematic.AssociatedFootprint
import dittotrace.schematic.Attributes
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinMap
import dittotrace.schematic.PinType
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.TopSheet
import dittotrace.schematic.Variant
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.schematic.files.saveSchematic
import dittotrace.schematic.withNetChain
import dittotrace.schematic.withVariantSymbols
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What KiCad's tests of its netlist exporters check. */
class KicadNetlistFilesTest {
    private fun board(schematic: Schematic, variant: String = "") = schematic.source(variant).netlist(NetlistUse.BOARD)

    private fun design(schematic: Schematic, variant: String = "") = schematic.source(variant).netlist(NetlistUse.DESIGN)

    private fun styled(text: String) = StyledText(text, TextFormat(Point(12700, 12700)))

    private fun NetlistSource.isIn(net: String, pin: String): Boolean =
        netlist(NetlistUse.DESIGN).nets.single { it.name == net }.nodes.any { "${it.reference}.${it.pad}" == pin }

    @Test
    fun groupsKeepTheGroupsInThem() {
        val groups = board(kicadSchematic("nested_groups")).groups
        val ids = groups.map { it.id }.toSet()
        assertTrue(ids.size >= 2)
        assertTrue(groups.any { group -> group.members.any { it in ids } })
    }

    @Test
    fun chainsOfNetsAreOnlyForBoards() {
        val bare = kicadSchematic("net_chains_four_nets")
        val chain = bare.source().chains.possible.single { it.chain.nets.size == 4 }.chain
        assertTrue(chain.from != null && chain.to != null)
        val named = checkNotNull(bare.withNetChain(chain.copy(name = "SIG_TEST")))

        assertFalse("<net_chains" in design(named).toXml(ORIGIN))
        assertFalse("<net_chains" in design(bare).toXml(ORIGIN))
        assertFalse("<net_chains" in board(bare).toXml(ORIGIN))

        val xml = board(named).toXml(ORIGIN)
        val written = xml.substringAfter("<net_chain name=\"SIG_TEST\"").substringBefore("</net_chain>")
        val ends = Regex("<terminal_pin ref=\"([^\"]*)\" pin=\"([^\"]*)\"").findAll(written).map { it.groupValues.drop(1) }.toSet()
        assertEquals(listOf(chain.from, chain.to).map { end -> listOf(end?.reference, end?.number) }.toSet(), ends.toSet<List<String?>>())
        val members = Regex("<member net=\"([^\"]*)\"").findAll(written).map { it.groupValues[1] }.toSet()
        assertEquals(chain.nets.toSet(), members)
    }

    @Test
    fun stackedPinsAreOnTheirNetOneByOne() {
        val nets = design(kicadSchematic("stacked_pin_nomenclature")).nets.filter { it.name == "VCC" || it.name == "GND" }
        val nodes = nets.map { net -> net.nodes.filter { it.reference == "R1" } }
        nodes.flatten().forEach { assertEquals(it.pad to PinType.PASSIVE, it.function to it.type) }
        val pads = nodes.map { onNet -> onNet.map { it.pad }.toSet() }.toSet()
        assertEquals(setOf(setOf("1", "2", "3", "4", "5"), setOf("6", "7", "9", "10", "11")), pads)
    }

    @Test
    fun eachUnitListsItsOwnPins() {
        val units = design(kicadSchematic("netlist_exporter_unit_metadata_per_unit")).part("U1").units.associate { it.name to it.pins }
        assertEquals(mapOf("A" to listOf("3", "2", "1"), "B" to listOf("6", "5", "7"), "C" to listOf("8", "4")), units)
    }

    @Test
    fun fieldsOfAnyUnitSpeakForThePart() {
        val schematic = kicadSchematic("issue19646/issue19646")
        fun with(vararg fields: Triple<Int, String, String>) = schematic.edited { item ->
            if (item is Symbol && item.instances.any { it.reference == "U4" }) {
                val unit = item.instances.first { it.reference == "U4" }.unit
                item.copy(
                    fields =
                    item.fields + fields.filter { it.first == unit }.map { Field(FieldKind.USER, it.second, styled(it.third)) },
                )
            } else {
                item
            }
        }
        fun exported(from: Schematic, name: String) = design(from).part("U4").fields.single { it.name == name }.text
        assertEquals("Acme", exported(with(Triple(1, "Maker", ""), Triple(3, "Maker", "Acme")), "Maker"))
        assertEquals("F28P65x OSC, RESET AND DEBUG", exported(with(Triple(3, "Page", "\${SHEETNAME}")), "Page"))
    }

    @Test
    fun longPinNumbersAreWhole() {
        val source = kicadSchematic("netlists/issue24330/issue24330").source()
        val (orcad, cadstar, pads) = Triple(source.toOrcad(ORIGIN), source.toCadstar(ORIGIN), source.toPads())
        for (pin in listOf("AAB10", "AAB11", "AAB12")) {
            assertTrue("( $pin " in orcad)
            assertTrue("U1   $pin " in cadstar || "U1   $pin\n" in cadstar)
            assertTrue("U1.$pin" in pads)
        }
    }

    @Test
    fun aListOfPartsFollowsTheVariantAndABoardDoesNot() {
        val schematic = kicadSchematic("issue24217/issue24217")
        val parts = design(schematic, "H0")
        assertEquals(listOf("10k", "2M"), listOf("R1", "R3").map { parts.part(it).value })
        assertTrue(parts.part("R2").attributes.isNotFitted)

        val base = design(schematic)
        assertEquals(listOf("6k2", "1M"), listOf("R1", "R3").map { base.part(it).value })
        assertFalse(base.part("R2").attributes.isNotFitted)

        val board = board(schematic, "H0")
        assertEquals("6k2", board.part("R1").value)
        assertEquals("10k", board.part("R1").variants.single { it.name == "H0" }.fields.single { it.name == "Value" }.text)
        val text = board.toKicad(ORIGIN).decodeToString().replace(Regex("\\s+"), " ")
        assertTrue("(value \"6k2\")" in text)
        assertFalse("(value \"10k\")" in text)
        assertTrue("(name \"Value\") \"10k\"" in text)
    }

    @Test
    fun whatAVariantLeavesOffTheBoardIsLeftOffThere() {
        val schematic = kicadSchematic("issue24217/issue24217").edited { item ->
            if (item is Symbol && item.instances.any { it.reference == "R1" }) {
                item.copy(
                    instances = item.instances.map { at ->
                        val own = at.variants["H0"] ?: Variant(item.attributes)
                        at.copy(variants = at.variants + ("H0" to own.copy(attributes = own.attributes.copy(isExcludedFromBoard = true))))
                    },
                )
            } else {
                item
            }
        }
        assertTrue(design(schematic, "H0").part("R1").attributes.isExcludedFromBoard)
        assertFalse(design(schematic).part("R1").attributes.isExcludedFromBoard)
        assertTrue(board(schematic, "H0").parts.none { it.reference == "R1" })
        assertTrue(board(schematic, "H0").nets.none { net -> net.nodes.any { it.reference == "R1" } })
    }

    @Test
    fun symbolsOfVariantsComeFromTheirLibrary() {
        val library = readSymbolLibrary(kicadFile("$DATA/issue25869/issue25869_lib.kicad_sym"))
        val asked = mutableListOf<LibraryId>()
        val schematic = kicadSchematic("issue25869/issue25869").withVariantSymbols { id -> library.symbols[id.name].also { asked += id } }
        assertEquals(listOf(LibraryId("vo_lib", "R_ALT")), asked)
        assertTrue("(symbol \"vo_lib:R_ALT\"" in saveSchematic(schematic).values.single().decodeToString())
        val fields = board(schematic).parts.single().variants.single { it.name == "Alt" }.fields
        assertEquals("Alternate (filled circle with X)", fields.single { it.name == "Description" }.text)
    }

    @Test
    fun aMappedPinReachesAllItsPads() {
        val footprint = LibraryId("Package_DFN_QFN", "DFN-8-1EP")
        val library = LibrarySymbol(
            LibraryId("", "LM358"),
            items = listOf("1" to -5080, "4" to 5080).map { (number, x) -> LibraryPin(number, "", PinType.PASSIVE, at = Point(x, 0)) },
            footprints = listOf(AssociatedFootprint(footprint, "DFN-8-EP")),
            pinMaps = listOf(PinMap("DFN-8-EP", mapOf("4" to "[4,9]"))),
        )
        val top = TopSheet(Uuid.random(), "a")
        val symbol = Symbol(
            Uuid.random(),
            library.id,
            at = Point(156210, 62230),
            fields = listOf(
                Field(FieldKind.REFERENCE, "Reference", styled("U1")),
                Field(FieldKind.FOOTPRINT, "Footprint", styled(footprint.toString())),
            ),
            instances = listOf(SymbolInstance(UuidPath(listOf(top.id)), "U1")),
        )
        val file = SheetFile(Uuid.random(), symbols = mapOf(library.id.toString() to library), items = Table.of(listOf(symbol)))
        val source = Schematic(mapOf("a" to file), listOf(top)).source()
        val pads = source.pads(source.symbols.all.single(), NetlistUse.DESIGN)
        assertEquals(listOf("1", "4", "9"), pads.map(PartPad::number))
        assertEquals(pads[1].net, pads[2].net)
        assertNotEquals(pads[0].net, pads[1].net)
    }

    @Test
    fun aPinThatUnitsShareIsOnTheNetWithAName() {
        val source = kicadSchematic("issue1768/issue1768").source()
        val part = source.partsById(NetlistUse.DESIGN).single { source.reference(it) == "VD1" }
        assertEquals("GND", source.pads(part, NetlistUse.DESIGN).single { it.number == "2" }.net)
        assertTrue(source.isIn("GND", "VD1.2"))
    }

    @Test
    fun areasActOnTheSymbolsThatAreInThemNow() {
        val schematic = kicadSchematic("netlists/multinetclasses/multinetclasses")
        val area = schematic.files.values.first().items.items.filterIsInstance<RuleArea>().first()
        val reference = design(schematic).parts.first().reference
        fun isNotFitted(at: Point): Boolean {
            val moved = schematic.edited { item ->
                when {
                    item is Symbol && item.instances.any { it.reference == reference } -> item.copy(at = at)
                    item is RuleArea && item.id == area.id -> item.copy(attributes = Attributes(isNotFitted = true))
                    else -> item
                }
            }
            return design(moved).part(reference).attributes.isNotFitted
        }
        assertTrue(isNotFitted(area.outline.line.box.center))
        assertFalse(isNotFitted(Point(-10_000_000, -10_000_000)))
    }

    @Test
    fun netsOfBusesHaveTheirClasses() {
        val nets = design(kicadSchematic("netlists/issue24220/issue24220")).nets.associateBy { it.name }
        for (name in listOf("/AD.1", "/AD.2")) assertTrue(nets.getValue(name).netClass.startsWith("ADI"))
    }
}
