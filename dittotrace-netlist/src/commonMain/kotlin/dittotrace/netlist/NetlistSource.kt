package dittotrace.netlist

import dittotrace.expressions.Surroundings
import dittotrace.model.LibraryId
import dittotrace.model.Memo
import dittotrace.model.StackedPins
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.compareNatural
import dittotrace.nets.NetClassFinder
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.RuleAreas
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.TextOwner
import dittotrace.schematic.connectivity.NetChainFinder
import dittotrace.schematic.connectivity.NetChains
import dittotrace.schematic.connectivity.Nets
import dittotrace.schematic.connectivity.SymbolPin
import dittotrace.schematic.find
import dittotrace.schematic.padOf
import dittotrace.schematic.partSuffix
import dittotrace.schematic.pinMap
import dittotrace.schematic.variantOf

/** What a netlist is for, which decides what is left out of it. */
enum class NetlistUse { DESIGN, BOARD, PARTS_LIST, SIMULATION }

/** A part: the [symbol] that stands for it, and the [others] on the same sheet that are more units of it. */
class PartSymbols(val symbol: PlacedSymbol, val others: List<PlacedSymbol>)

/** A pin of a part that a net reaches, where the pin's symbol is placed. */
class PinOnNet(val symbol: PlacedSymbol, val pin: SymbolPin, val reference: String)

/** A net with the pins it reaches, those of parts and those of symbols that are not parts. */
class NetPins(val name: String, val hasNoConnect: Boolean, val pins: List<PinOnNet>)

/** A pad of a part, the net it is on and the [pinName] that the net reaches it by. */
data class PartPad(val number: String, val net: String, val pinName: String, internal val pin: String)

/**
 * What netlists are made from: the symbols of a [variant] of a schematic and its [nets]. [padsOf] knows the numbers of the pads
 * of a footprint, or nothing where the footprint is not known. It can serve many threads.
 */
class NetlistSource(
    schematic: Schematic,
    val nets: Nets,
    private val surroundings: Surroundings,
    val variant: String = "",
    private val padsOf: (LibraryId) -> Set<String> = { emptySet() },
) {
    val symbols: PlacedSymbols = PlacedSymbols(schematic, variant)
    val chains: NetChains = NetChainFinder().find(symbols, nets)
    val classes: NetClassFinder =
        schematic.settings.netClasses.let { NetClassFinder(nets.withLabelClasses(it), chains.patterns(it)) }
    val texts: SchematicTexts = SchematicTexts(symbols, surroundings, nets.facts(classes))
    val areas: RuleAreas = RuleAreas(texts)

    /** The same with another variant of the design. */
    fun withVariant(name: String): NetlistSource =
        if (name == variant) this else NetlistSource(symbols.schematic, nets, surroundings, name, padsOf)

    private val hierarchy = schematic.hierarchy
    private val references = Memo<Pair<UuidPath, Uuid>, String>()
    private val byReference: Map<String, List<PlacedSymbol>> by lazy { symbols.all.groupBy { reference(it).lowercase() } }
    private val byPart: Map<Pair<String, LibraryId>, List<PlacedSymbol>> by lazy {
        symbols.all.groupBy { it.baseReference to it.symbol.source }
    }
    private val pads = Memo<LibraryId, Set<String>>()

    /** What the symbol is called, without its unit. */
    fun reference(it: PlacedSymbol): String = references.getOrPut(
        it.place.path to it.symbol.id,
    ) { symbols.reference(it, withUnit = false) }

    /** All the symbols that have the reference of [it], sheet by sheet. */
    fun unitsOf(it: PlacedSymbol): List<PlacedSymbol> = byReference.getValue(reference(it).lowercase())

    fun isLeftOut(it: PlacedSymbol, use: NetlistUse): Boolean = when (use) {
        NetlistUse.DESIGN -> false
        NetlistUse.BOARD -> areas.attributes(it).isExcludedFromBoard
        NetlistUse.PARTS_LIST -> areas.attributes(it).isExcludedFromParts
        NetlistUse.SIMULATION -> areas.attributes(it).isExcludedFromSimulation
    }

    /** The parts, sheet by sheet and in the order of their references. A part on several sheets comes with the first, or with the sheet it is named after. */
    fun parts(use: NetlistUse): List<PartSymbols> {
        val taken = HashSet<String>()
        return symbols.all.groupBy { it.place }.flatMap { (_, onSheet) ->
            val sorted = onSheet.filter { !isLeftOut(it, use) }
                .sortedWith { a, b ->
                    compareNatural(reference(a), reference(b), ignoreCase = true).ifSame { a.symbol.id.compareTo(b.symbol.id) }
                }
            sorted.runsOf { a, b -> compareNatural(reference(a), reference(b), ignoreCase = true) == 0 }
                .flatMap { if (use == NetlistUse.BOARD) apart(it) else listOf(it) }
                .filter { isPart(it[0], taken) { other -> isLeftOut(other, use) } }
                .map { PartSymbols(it[0], it.subList(1, it.size)) }
        }
    }

    /** The [symbols] of one reference, each with those that are other units of its part. A board needs the parts that share a name by mistake. */
    private fun apart(symbols: List<PlacedSymbol>): List<List<PlacedSymbol>> {
        if (symbols.size == 1) return listOf(symbols)
        val parts = ArrayList<MutableList<PlacedSymbol>>()
        for (it in symbols) {
            val part = if (isOneUnit(it)) {
                null
            } else {
                parts.find { part ->
                    !isOneUnit(part[0]) && part.none { other -> other.unit == it.unit }
                }
            }
            if (part == null) parts += arrayListOf(it) else part += it
        }
        return parts
    }

    private fun isOneUnit(it: PlacedSymbol) = (symbols.drawn(it)?.unitCount ?: 1) <= 1

    internal fun isPart(it: PlacedSymbol, taken: MutableSet<String>, isLeftOut: (PlacedSymbol) -> Boolean): Boolean {
        val reference = reference(it)
        if (reference.startsWith("#")) return false
        val drawn = symbols.drawn(it) ?: return false
        return drawn.unitCount <= 1 || (!isNamedAfterOther(it, isLeftOut) && taken.add(reference))
    }

    /** Whether the part is named after the sheet of another of its units, which then stands for it. */
    private fun isNamedAfterOther(it: PlacedSymbol, isLeftOut: (PlacedSymbol) -> Boolean): Boolean {
        val suffix = symbols.partSuffix(it)
        if (suffix.isEmpty() || suffix == it.place.referenceSuffix) return false
        return byPart.getValue(it.baseReference to it.symbol.source).any { other ->
            other.place.referenceSuffix == suffix && symbols.partSuffix(other) == suffix && !isLeftOut(other)
        }
    }

    /** The nets with pins on them. The pins are in the order of their references and numbers, and each is there once. */
    fun netPins(use: NetlistUse): List<NetPins> = nets.all.items.filter { !it.isBus && it.name.isNotEmpty() }.map { net ->
        val pins = net.subnets.flatMap { subnet ->
            val place = hierarchy[subnet.place.path]
            subnet.members.mapNotNull { member ->
                val pin = member.pin ?: return@mapNotNull null
                val symbol = PlacedSymbol(place ?: return@mapNotNull null, pin.symbol)
                if (isLeftOut(symbol, use)) null else PinOnNet(symbol, pin, reference(symbol))
            }
        }
        val sorted = pins.sortedWith(compareBy({ it.reference }, { it.pin.number }))
        NetPins(
            net.name,
            net.subnets.any { it.hasNoConnect },
            sorted.runsOf { a, b ->
                val isOnePart = use != NetlistUse.BOARD || a.symbol == b.symbol || !isOneUnit(a.symbol)
                a.reference == b.reference && a.pin.number == b.pin.number && isOnePart
            }.map { it[0] },
        )
    }

    /** The pads that a pin of the symbol goes to: more than one for a stack of pins, and none where the footprint has no pad for it. */
    fun padsOf(it: PlacedSymbol, pin: String): List<String> {
        val footprint = LibraryId.parse(text(it, FieldKind.FOOTPRINT))?.takeIf { id -> !id.isEmpty }
        val choice = pinMapChoice(it)
        val mapped = choice.padOf(pin, symbols.drawn(it)?.pinMap(choice, footprint))
        val known = footprint?.let { id -> pads.getOrPut(id) { padsOf(id) } }.orEmpty()
        val own = StackedPins.parse(mapped ?: pin).expanded()
        val isUnknown = mapped == null && known.isNotEmpty() && pin !in known
        return if (isUnknown && own.none { it in known }) emptyList() else own
    }

    /** The choice that is made for the symbol, or for the first unit where the symbol leaves it to that. */
    private fun pinMapChoice(it: PlacedSymbol): PinMapChoice {
        val own = ownPinMapChoice(it)
        if (own.mode != PinMapChoice.Mode.DELEGATE) return own
        val first = unitsOf(it).find { other -> other.symbol.id != it.symbol.id && other.unit == 1 } ?: return PinMapChoice.DEFAULT
        return ownPinMapChoice(first).takeIf { choice -> choice.mode != PinMapChoice.Mode.DELEGATE } ?: PinMapChoice.DEFAULT
    }

    private fun ownPinMapChoice(it: PlacedSymbol) = symbols.variantOf(it)?.pinMap ?: it.symbol.pinMap

    /**
     * The pads of a part with their nets, by their numbers. Where units share a pin and the nets differ, a net with a name that
     * somebody gave it comes before one without. Two pins that go to one pad but are on different nets are both there.
     */
    fun pads(part: PlacedSymbol, use: NetlistUse): List<PartPad> {
        val library = symbols.drawn(part) ?: return emptyList()
        if (reference(part).startsWith("#") || library.isPower) return emptyList()
        val units = if (library.unitCount > 1) unitsOf(part).filter { !isLeftOut(it, use) } else listOf(part)
        val all = units.flatMap(::padsOfUnit).sortedWith { a, b -> compareNatural(a.number, b.number, ignoreCase = true) }
        return all.runsOf { a, b -> a.number == b.number }.flatMap(::withoutRepeats)
    }

    private fun padsOfUnit(unit: PlacedSymbol): List<PartPad> {
        val sheet = nets.sheet(unit.place.path) ?: return emptyList()
        return sheet.wiring.pinsOf(unit.symbol.id).flatMap { at ->
            val item = sheet.wiring.items[at]
            val pin = checkNotNull(item.pin)
            val net = nets.netOf(unit.place.path, item.id)?.name
            if (net == null) emptyList() else padsOf(unit, pin.number).map { PartPad(it, net, pinName(pin.name, it), pin.number) }
        }
    }

    private fun withoutRepeats(same: List<PartPad>): List<PartPad> {
        val left = same.toMutableList()
        val kept = mutableListOf<PartPad>()
        while (left.isNotEmpty()) {
            var best = left.removeFirst()
            val others = left.iterator()
            while (others.hasNext()) {
                val other = others.next()
                val isOtherPin = best.pin.isNotEmpty() && other.pin.isNotEmpty() && best.pin != other.pin
                if (isOtherPin && best.net != other.net) continue
                if (isUnnamed(best.net) && !isUnnamed(other.net)) best = other
                others.remove()
            }
            kept += best
        }
        return kept
    }

    /** What a pad is called that a pin of [name] goes to. */
    internal fun pinName(name: String, pad: String): String = if (name.isEmpty()) pad else "${name}_$pad"

    private companion object {
        /** Whether nobody named the net and it is called after a pin. */
        fun isUnnamed(net: String) = net.startsWith("Net-(") || net.startsWith("unconnected-(")
    }
}

internal inline fun Int.ifSame(next: () -> Int): Int = if (this == 0) next() else this

/** The runs of elements that are the same as the first of their run. */
internal inline fun <T> List<T>.runsOf(isSame: (T, T) -> Boolean): List<List<T>> {
    val runs = mutableListOf<List<T>>()
    var from = 0
    for (i in 1..size) {
        if (i < size && isSame(this[from], this[i])) continue
        runs += subList(from, i)
        from = i
    }
    return if (isEmpty()) emptyList() else runs
}

/** The pins of all units of a symbol, by their numbers and each number once. */
fun LibrarySymbol.pinsByNumber() = pins.sortedWith { a, b ->
    compareNatural(
        a.number,
        b.number,
        ignoreCase = true,
    )
}.runsOf { a, b -> a.number == b.number }.map { it[0] }

/**
 * The symbols that stand for parts, sheet by sheet and in the order of their ids. With a [top], only what is on that sheet
 * and those below it is looked at.
 */
fun NetlistSource.partsById(use: NetlistUse, top: SheetPlace? = null): List<PlacedSymbol> {
    val taken = HashSet<String>()
    fun isLeft(it: PlacedSymbol) = (top != null && !it.place.isWithin(top)) || isLeftOut(it, use)
    return symbols.all.groupBy { it.place }.flatMap { (_, onSheet) ->
        onSheet.filter { !isLeft(it) }.sortedBy { it.symbol.id }.filter { isPart(it, taken, ::isLeft) }
    }
}

/** The text of a field of a fixed kind as it is shown. */
fun NetlistSource.text(it: PlacedSymbol, kind: FieldKind): String =
    it.symbol.fields.find(kind)?.let { field -> texts.shown(TextOwner.OfSymbol(it), field) }.orEmpty()
