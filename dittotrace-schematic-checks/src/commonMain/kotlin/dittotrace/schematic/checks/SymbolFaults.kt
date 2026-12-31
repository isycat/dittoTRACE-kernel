package dittotrace.schematic.checks

import dittotrace.drawing.Figure
import dittotrace.model.StackedPins
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinType
import dittotrace.schematic.PowerScope

/** What is wrong, or at least odd, in a symbol of a library. */
sealed interface SymbolFault {
    data object NoReference : SymbolFault

    /** The reference ends in a digit or a `?`, where numbers are put. */
    data class NumberedReference(val reference: String) : SymbolFault

    /** Both pins stand for [number] in one body style. */
    data class PinsOfOneNumber(val number: String, val first: LibraryPin, val second: LibraryPin) : SymbolFault

    /** A power symbol is to have one unit. */
    data class PowerUnits(val count: Int) : SymbolFault

    /** A power symbol is to have one pin. */
    data class PowerPins(val count: Int) : SymbolFault

    /** The pin of a power symbol neither takes nor gives power. */
    data class PowerPinType(val pin: LibraryPin) : SymbolFault

    /** The pin of a power symbol need not be hidden to name its net. */
    data class HiddenPinOfPower(val pin: LibraryPin) : SymbolFault

    /** The pin joins its symbol to a net that no one sees. */
    data class HiddenPowerPin(val pin: LibraryPin) : SymbolFault

    data class PinOffGrid(val pin: LibraryPin) : SymbolFault

    data class EmptyGraphic(val graphic: LibraryGraphic) : SymbolFault
}

/** The pins of a [whole][dittotrace.schematic.whole] symbol that stand for the same number, each with the first such pin before it. */
fun LibrarySymbol.pinsOfOneNumber(): List<SymbolFault.PinsOfOneNumber> {
    val pinsOf = HashMap<String, MutableList<LibraryPin>>()
    return pins.flatMap { pin ->
        StackedPins.parse(pin.number).expanded().distinct().mapNotNull { number ->
            val others = pinsOf.getOrPut(number) { mutableListOf() }
            val first = others.find { it.bodyStyle == 0 || pin.bodyStyle == 0 || it.bodyStyle == pin.bodyStyle }
            others += pin
            first?.let { SymbolFault.PinsOfOneNumber(number, it, pin) }
        }
    }
}

/** What is wrong in a [whole][dittotrace.schematic.whole] symbol whose pins are to be on a grid of [pitch]. */
fun LibrarySymbol.faults(pitch: Int = SMALLEST_PITCH): List<SymbolFault> = buildList {
    val reference = field(FieldKind.REFERENCE)?.text.orEmpty()
    if (reference.isEmpty()) add(SymbolFault.NoReference)
    if (reference.isNotEmpty() && (reference.last() in '0'..'9' || reference.last() == '?')) {
        add(SymbolFault.NumberedReference(reference))
    }
    addAll(pinsOfOneNumber())
    if (isPower) addAll(faultsOfPower())
    val step = maxOf(pitch, SMALLEST_PITCH)
    for (pin in pins) {
        if (power != PowerScope.GLOBAL && pin.type == PinType.POWER_INPUT && !pin.isVisible) add(SymbolFault.HiddenPowerPin(pin))
        if (pin.at.x % step != 0 || pin.at.y % step != 0) add(SymbolFault.PinOffGrid(pin))
    }
    for (item in items) if (item is LibraryGraphic && item.graphic.figure.isEmpty()) add(SymbolFault.EmptyGraphic(item))
}

private fun LibrarySymbol.faultsOfPower(): List<SymbolFault> = buildList {
    if (unitCount != 1) add(SymbolFault.PowerUnits(unitCount))
    if (pins.size != 1) add(SymbolFault.PowerPins(pins.size))
    val pin = pins.firstOrNull() ?: return@buildList
    if (pin.type != PinType.POWER_INPUT && pin.type != PinType.POWER_OUTPUT) add(SymbolFault.PowerPinType(pin))
    if (pin.type == PinType.POWER_INPUT && !pin.isVisible) add(SymbolFault.HiddenPinOfPower(pin))
}

private fun Figure.isEmpty(): Boolean = when (this) {
    is Figure.Circle -> center == edge
    is Figure.Rectangle -> start == end
    is Figure.Ellipse -> majorRadius <= 0 || minorRadius <= 0 || (isArc && startAngle == endAngle)
    else -> false
}

/** 25 thousandths of an inch: wires cannot be drawn to pins on a finer grid. */
private const val SMALLEST_PITCH = 6350
