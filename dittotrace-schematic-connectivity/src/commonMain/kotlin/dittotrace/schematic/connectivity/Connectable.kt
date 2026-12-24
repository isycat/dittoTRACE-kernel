package dittotrace.schematic.connectivity

import dittotrace.expressions.VariableText
import dittotrace.geometry.Point
import dittotrace.model.StackedPins
import dittotrace.model.Uuid
import dittotrace.schematic.BusEntry
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedPin
import dittotrace.schematic.PowerScope
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.Symbol

/** A pin of a symbol on a sheet: what the library says of it, with the use that was chosen for it. */
class SymbolPin internal constructor(
    val symbol: Symbol,
    val library: LibraryPin,
    val placed: PlacedPin,
    private val scope: PowerScope?,
) {
    val number: String get() = library.number

    /** The name of the pin, or of the use chosen for it. */
    val name: String = placed.alternate.ifEmpty { library.name }

    val type: PinType = library.alternates[placed.alternate]?.type ?: library.type

    /** The pad that stands for all those of the pin. */
    val pad: String by lazy(LazyThreadSafetyMode.PUBLICATION) { StackedPins.parse(library.number).smallest }

    /** Whether the pin belongs to a symbol that is there to name a net, not a part. */
    val isOfPowerSymbol: Boolean get() = scope != null

    /** How far the pin's name reaches where it names its net. A hidden power input of a part does so in the whole design. */
    val power: PowerScope?
        get() = if (type != PinType.POWER_INPUT) null else scope ?: if (library.isVisible) null else PowerScope.GLOBAL

    /** Whether another pin of the symbol, with another number, has the same name. */
    var sharesName: Boolean = false
        internal set
}

/** Something on a sheet that can be connected: a wire, a label and so on, or one pin of a symbol or of a sheet. */
class Connectable private constructor(
    val id: Uuid,
    val kind: Kind,
    val item: SchematicItem,
    val at: Point,
    val end: Point,
    val pin: SymbolPin?,
    val sheetPin: SheetPin?,
) {
    enum class Kind {
        PIN,
        SHEET_PIN,
        LOCAL_LABEL,
        GLOBAL_LABEL,
        HIERARCHICAL_LABEL,
        DIRECTIVE,
        WIRE,
        BUS,
        JUNCTION,
        NO_CONNECT,

        /** The end of a wire at a bus. */
        BUS_WIRE_ENTRY,
        BUS_BUS_ENTRY,
        ;

        val isLine: Boolean get() = this == WIRE || this == BUS
        val isEntry: Boolean get() = this == BUS_WIRE_ENTRY || this == BUS_BUS_ENTRY
        val isLabel: Boolean get() = this in SHEET_PIN..DIRECTIVE
    }

    constructor(pin: SymbolPin, at: Point) : this(pin.placed.id, Kind.PIN, pin.symbol, at, at, pin, null)
    constructor(sheet: Sheet, pin: SheetPin) : this(pin.id, Kind.SHEET_PIN, sheet, pin.at, pin.at, null, pin)

    val hasTwoEnds: Boolean get() = kind.isLine || kind.isEntry

    /** Whether the text it names a net by has variables. */
    internal val hasVariables: Boolean
        get() = when {
            sheetPin != null -> VariableText.hasVariables(sheetPin.name)
            pin != null -> pin.isOfPowerSymbol && VariableText.hasVariables(pin.symbol.field(FieldKind.VALUE)?.text.orEmpty())
            item is Label -> VariableText.hasVariables(item.text) || item.fields.any { VariableText.hasVariables(it.text) }
            else -> false
        }

    override fun toString(): String = "$kind $id"

    companion object {
        private fun of(item: SchematicItem, kind: Kind, at: Point, end: Point = at) = Connectable(item.id, kind, item, at, end, null, null)

        /** What of [item] can be connected. Of a symbol, those are the pins of its [unit]. */
        fun forEach(item: SchematicItem, unit: Int, library: LibrarySymbol?, visit: (Connectable) -> Unit) {
            when (item) {
                is Symbol -> if (library != null) {
                    for (pin in pinsOf(item, unit, library)) visit(Connectable(pin, item.placed(pin.library.at)))
                }
                is Sheet -> for (pin in item.pins) visit(Connectable(item, pin))
                is Line -> when (item.kind) {
                    Line.Kind.WIRE -> visit(of(item, Kind.WIRE, item.start, item.end))
                    Line.Kind.BUS -> visit(of(item, Kind.BUS, item.start, item.end))
                    Line.Kind.NOTE -> Unit
                }
                is Label -> visit(of(item, kindOf(item), item.at))
                is Junction -> visit(of(item, Kind.JUNCTION, item.at))
                is NoConnect -> visit(of(item, Kind.NO_CONNECT, item.at))
                is BusEntry -> visit(of(item, if (item.joinsBuses) Kind.BUS_BUS_ENTRY else Kind.BUS_WIRE_ENTRY, item.at, item.end))
                else -> Unit
            }
        }

        private fun kindOf(label: Label) = when (label.kind) {
            Label.Kind.LOCAL -> Kind.LOCAL_LABEL
            Label.Kind.GLOBAL -> Kind.GLOBAL_LABEL
            Label.Kind.HIERARCHICAL -> Kind.HIERARCHICAL_LABEL
            Label.Kind.DIRECTIVE -> Kind.DIRECTIVE
        }

        /**
         * The pins of a [symbol] in its [unit], each with the placed pin of its number. Where the library symbol has pins that
         * the placed one lacks, these take the ids left over, and after them ids made from the symbol's.
         */
        fun pinsOf(symbol: Symbol, unit: Int, library: LibrarySymbol): List<SymbolPin> {
            val byNumber = HashMap<String, ArrayDeque<PlacedPin>>()
            for (pin in symbol.pins) byNumber.getOrPut(pin.number) { ArrayDeque() } += pin
            val drawn = library.pins.filter { it.bodyStyle == 0 || it.bodyStyle == symbol.bodyStyle }
            val matched = drawn.map { byNumber[it.number]?.removeFirstOrNull() }
            val taken = matched.filterNotNullTo(HashSet())
            val left = symbol.pins.filterTo(ArrayDeque()) { it !in taken }
            var made = symbol.id
            val pins = drawn.mapIndexed { i, pin ->
                val placed = matched[i] ?: left.removeFirstOrNull()?.copy(number = pin.number) ?: run {
                    made = made.next()
                    PlacedPin(pin.number, made)
                }
                SymbolPin(symbol, pin, placed, library.power)
            }.filter { unit == 0 || it.library.unit == 0 || it.library.unit == unit }
            val numbers = HashMap<String, HashSet<String>>()
            for (pin in pins) if (pin.type != PinType.NO_CONNECT) numbers.getOrPut(pin.name) { HashSet() } += pin.number
            for (pin in pins) pin.sharesName = numbers[pin.name]?.let { it.size > 1 || pin.number !in it } == true
            return pins
        }
    }
}
