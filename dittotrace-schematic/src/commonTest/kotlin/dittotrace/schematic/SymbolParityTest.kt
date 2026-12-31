package dittotrace.schematic

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import kotlin.test.Test
import kotlin.test.assertEquals

class SymbolParityTest {
    private val value = Field(FieldKind.VALUE, "Value", StyledText("10k", TextFormat(Point(12700, 12700))))
    private val maker = value.copy(kind = FieldKind.USER, name = "Maker", content = value.content.copy(text = "ACME"))
    private val pin = LibraryPin("1", "A", PinType.PASSIVE, unit = 1)
    private val other = LibraryPin("2", "B", PinType.INPUT, at = Point(25400, 0), unit = 1)
    private val symbol =
        LibrarySymbol(LibraryId("L", "S"), listOf(value), listOf(pin, other), keywords = "part", footprintFilters = listOf("R_*"))

    private val nothing = SymbolParity(
        hasMissingFields = false,
        hasFieldTexts = false,
        hasAlternatePins = false,
        hasExcludedFromBoard = false,
        hasExcludedFromPositions = false,
    )

    private fun symbol(vararg pins: LibraryPin) = symbol.copy(items = pins.asList())

    /** That the [changed] symbol is another one, but where [counting] is given only if that counts. */
    private fun check(changed: LibrarySymbol, counting: SymbolParity? = null) {
        assertEquals(counting != null, nothing.isSame(symbol, changed), "$changed")
        if (counting != null) assertEquals(false, counting.isSame(symbol, changed), "$changed")
    }

    @Test
    fun changesOfTheSymbolAreSeen() {
        assertEquals(true, SymbolParity().isSame(symbol, symbol.copy()))
        check(symbol.copy(power = PowerScope.LOCAL))
        check(symbol.copy(unitCount = 2))
        check(symbol.copy(unitNames = mapOf(1 to "Gate")))
        check(symbol.copy(keywords = "other"))
        check(symbol.copy(footprintFilters = listOf("R_*", "C_*")))
        check(symbol.copy(pinNameOffset = symbol.pinNameOffset + 1))
        check(symbol.copy(hasLockedUnits = true))
        check(symbol.copy(showsPinNames = false), nothing.copy(hasPinVisibility = true))
        check(symbol.copy(showsPinNumbers = false), nothing.copy(hasPinVisibility = true))
        check(symbol.copy(attributes = Attributes(isExcludedFromBoard = true)), nothing.copy(hasExcludedFromBoard = true))
        check(symbol.copy(attributes = Attributes(isExcludedFromParts = true)), nothing.copy(hasExcludedFromParts = true))
        check(symbol.copy(attributes = Attributes(isExcludedFromPositions = true)), nothing.copy(hasExcludedFromPositions = true))
        check(symbol.copy(attributes = Attributes(isNotFitted = true)), nothing.copy(hasNotFitted = true))
    }

    @Test
    fun changesOfPinsAreSeen() {
        check(symbol(pin.copy(type = PinType.OUTPUT), other))
        check(symbol(pin.copy(at = Point(1, 0)), other))
        check(symbol(pin.copy(number = "3"), other))
        check(symbol(pin, other, pin.copy(number = "3")))
        check(symbol(pin))
        check(symbol(pin.copy(isVisible = false), other), nothing.copy(hasPinVisibility = true))
        val alternates = mapOf("SDA" to PinAlternate("SDA", PinType.OUTPUT, PinShape.CLOCK))
        check(symbol(pin.copy(alternates = alternates), other), nothing.copy(hasAlternatePins = true))
        assertEquals(true, SymbolParity().isSame(symbol, symbol(other, pin)))
    }

    @Test
    fun pinsOfOneNumberArePairedOneToOne() {
        val twin = pin.copy(at = Point(0, 25400))
        assertEquals(true, SymbolParity().isSame(symbol(pin, twin), symbol(twin, pin)))
        assertEquals(false, SymbolParity().isSame(symbol(pin, twin), symbol(pin, pin)))
        assertEquals(false, SymbolParity().isSame(symbol(pin, pin), symbol(pin, twin)))
    }

    @Test
    fun changesOfFieldsAreSeen() {
        val more = symbol.copy(fields = listOf(value, maker))
        check(more, nothing.copy(hasExtraFields = true))
        assertEquals(true, nothing.isSame(more, symbol))
        assertEquals(false, nothing.copy(hasMissingFields = true).isSame(more, symbol))
        fun field(change: Field) = symbol.copy(fields = listOf(change))
        check(field(value.copy(content = value.content.copy(text = "22k"))), nothing.copy(hasFieldTexts = true))
        check(field(value.copy(isVisible = !value.isVisible)), nothing.copy(hasFieldVisibility = true))
        check(field(value.copy(at = Point(1000, 2000))), nothing.copy(hasFieldPositions = true))
        val large = value.content.copy(format = TextFormat(Point(25400, 25400)))
        check(field(value.copy(content = large)), nothing.copy(hasFieldStyle = true))
    }
}
