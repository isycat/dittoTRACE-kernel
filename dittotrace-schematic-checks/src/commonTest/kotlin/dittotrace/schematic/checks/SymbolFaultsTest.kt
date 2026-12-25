package dittotrace.schematic.checks

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals

class SymbolFaultsTest {
    private val pin = LibraryPin("1", "A", PinType.PASSIVE)
    private val symbol = LibrarySymbol(
        LibraryId("L", "S"),
        listOf(Field(FieldKind.REFERENCE, "Reference", styled("U"))),
        listOf(pin),
    )

    private fun reference(text: String) = symbol.copy(fields = symbol.fields.map { it.withText(text) })

    @Test
    fun nativeCapturedDuplicatePinsMatchChecker() {
        val gate = readSymbolLibrary(kicadFile("qa/data/eeschema/libs/4xxx.kicad_sym")).symbols.getValue("4001")
        assertEquals(emptyList(), gate.pinsOfOneNumber())
        val first = gate.pins.first()
        val changes = mapOf(
            first to true,
            first.copy(bodyStyle = 99) to false,
            first.copy(bodyStyle = 0) to true,
            first.copy(unit = 0) to true,
            first.copy(number = "[${first.number},98765]") to true,
            first.copy(number = "[98765,98765]") to false,
            first.copy(number = "[malformed") to false,
        )
        for ((extra, isTwice) in changes) {
            assertEquals(isTwice, gate.copy(items = gate.items + extra).pinsOfOneNumber().isNotEmpty(), "$extra")
        }
    }

    @Test
    fun referencesEndInALetter() {
        assertEquals(emptyList(), symbol.faults())
        assertEquals(listOf<SymbolFault>(SymbolFault.NoReference), reference("").faults())
        for (text in listOf("U1", "U?")) assertEquals(listOf<SymbolFault>(SymbolFault.NumberedReference(text)), reference(text).faults())
    }

    @Test
    fun powerSymbolsHaveOnePowerPin() {
        val input = pin.copy(type = PinType.POWER_INPUT)
        val power = symbol.copy(power = PowerScope.GLOBAL, items = listOf(input))
        assertEquals(emptyList(), power.faults())
        val hidden = input.copy(isVisible = false)
        assertEquals(listOf<SymbolFault>(SymbolFault.HiddenPinOfPower(hidden)), power.copy(items = listOf(hidden)).faults())
        assertEquals(listOf<SymbolFault>(SymbolFault.HiddenPowerPin(hidden)), symbol.copy(items = listOf(hidden)).faults())
        assertEquals(listOf<SymbolFault>(SymbolFault.PowerPins(0)), power.copy(items = emptyList()).faults())
        assertEquals(
            listOf(SymbolFault.PowerUnits(2), SymbolFault.PowerPinType(pin)),
            power.copy(items = listOf(pin), unitCount = 2).faults(),
        )
    }

    @Test
    fun pinsAreOnTheGridAndShapesHaveASize() {
        val off = pin.copy(at = Point(6350, 0))
        assertEquals(emptyList(), symbol.copy(items = listOf(off)).faults())
        assertEquals(listOf<SymbolFault>(SymbolFault.PinOffGrid(off)), symbol.copy(items = listOf(off)).faults(12700))
        val dot = LibraryGraphic(Graphic(Figure.Circle(Point.ZERO, Point.ZERO)))
        val ring = LibraryGraphic(Graphic(Figure.Circle(Point.ZERO, 100)))
        assertEquals(listOf<SymbolFault>(SymbolFault.EmptyGraphic(dot)), symbol.copy(items = listOf(dot, ring)).faults())
    }

    @Test
    fun outdatedSymbolsListsRevisedInstances() {
        val project = kicadProject("ctrl-board", folder = "qa/data/common/git/mdw_ctrl_board").schematic
        val passives = readSymbolLibrary(kicadFile("qa/data/eeschema/outdated_symbols/passives.kicad_sym")).symbols
        val libraries = object : Libraries {
            override fun symbol(id: LibraryId): Lookup<LibrarySymbol> =
                passives[id.name]?.takeIf { id.library == "acme-passives" }?.let { Lookup.Found(it) } ?: Lookup.NoLibrary

            override fun footprint(id: LibraryId): Lookup<Set<String>> = Lookup.NoLibrary
        }
        val outdated = project.outdatedSymbols(libraries).flatMap { (path, handles) ->
            handles.map { project.files.getValue(path).items[it] as Symbol }
        }
        val resistors = PlacedSymbols(project).all.map { it.symbol }.filter { it.source == LibraryId("acme-passives", "R") }
        assertEquals(21, resistors.size)
        assertEquals(resistors.map { it.id }.toSet(), outdated.map { it.id }.toSet())
    }
}
