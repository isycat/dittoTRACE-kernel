package dittotrace.schematic.connectivity

import dittotrace.model.Uuid
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedPin
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Symbol
import kotlin.test.Test
import kotlin.test.assertEquals

class PinNetNameTest {
    private val id = checkNotNull(Uuid.parse("00000000-0000-0000-0000-000000000001"))
    private val owner = PinOwner(id, "U2", "U2B")
    private val symbol = TestPart("U2", dittotrace.geometry.Point.ZERO).symbol

    private fun pin(name: String, number: String = "3", sharesName: Boolean = false) =
        SymbolPin(symbol, LibraryPin(number, name, PinType.INPUT), PlacedPin(number, id), null).also { it.sharesName = sharesName }

    @Test
    fun namesOfPinsAreUsedBeforeTheirNumbers() {
        assertEquals("Net-(U2B-IN)", netNameOf(pin("IN"), owner, isAlone = false))
        assertEquals("Net-(U2-Pad3)", netNameOf(pin("3"), owner, isAlone = false))
        assertEquals("Net-(U2-Pad3)", netNameOf(pin(""), owner, isAlone = false))
    }

    @Test
    fun namesThatDoNotTellAPinTakeItsNumberToo() {
        assertEquals("Net-(U2B-IN-Pad3)", netNameOf(pin("IN", sharesName = true), owner, isAlone = false))
        assertEquals("unconnected-(U2B-IN-Pad3)", netNameOf(pin("IN"), owner, isAlone = true))
    }

    @Test
    fun stackedPinsGoByTheLowestAndNamesAreEscaped() {
        assertEquals("unconnected-(U2B-A{slash}B-Pad2)", netNameOf(pin("A/B\n", "[10,2]"), owner, isAlone = true))
        assertEquals("unconnected-(U2B-A{slash}B-Pad2{slash}3)", netNameOf(pin("A/B\n", "2/3"), owner, isAlone = true))
    }

    @Test
    fun symbolsWithoutNumbersAreToldByTheirIds() {
        val hash = id.hash32()
        assertEquals("Net-(U?-$hash-Pad2)", netNameOf(pin("IN", "[10,2]"), PinOwner(id, "U?", "U?B"), isAlone = false))
        assertEquals("unconnected-($id-Pad2)", netNameOf(pin("IN", "[10,2]"), PinOwner(id, "", ""), isAlone = true))
        assertEquals("Net-($id-Pad3/4)", netNameOf(pin("IN", "3/4"), PinOwner(id, "", ""), isAlone = false))
    }

    @Test
    fun anAlternateDoesNotChangeTheNameOfTheNet() {
        val schematic = kicadSchematic("issue22286/bugtest")
        val nets = netsOf(schematic)
        val place = schematic.hierarchy.places[0]
        val symbols = PlacedSymbols(schematic)
        val sheet = checkNotNull(nets.sheet(place.path))
        val connector = symbols.all.single { symbols.reference(it, withUnit = false) == "J1" }.symbol
        val pin = checkNotNull(sheet.wiring.pinsOf(connector.id).map { sheet.wiring.items[it].pin }.single { it?.number == "8" })
        assertEquals("8.pow", pin.name)
        assertEquals(PinType.POWER_INPUT, pin.type)
        val named = PinOwner(connector.id, "J1", "J1")
        assertEquals("Net-(J1-Pad8)", netNameOf(pin, named, isAlone = false))
        assertEquals("unconnected-(J1-Pad8)", netNameOf(pin, named, isAlone = true))
        assertEquals(false, nets.netOf(place.path, pin.placed.id)?.name?.startsWith("unconnected-("))
        assertEquals(1, schematic.items<Symbol>().count { it.id == connector.id })
    }
}
