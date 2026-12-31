package dittotrace.schematic.editing

import dittotrace.geometry.Box
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.connectivity.Connectable
import dittotrace.schematic.connectivity.SheetWiring
import dittotrace.schematic.pinsOf

/** A [symbol] that is drawn with its pins in the places of others, as [places] says. The sheet keeps a library symbol for it. */
fun SheetDraft.withPinsMoved(symbol: Symbol, places: Map<LibraryPin, LibraryPin>): Symbol {
    val library = file.librarySymbol(symbol) ?: return symbol
    val items = library.items.map { item ->
        val other = places[item]
        if (item is LibraryPin && other != null) item.copy(at = other.at, direction = other.direction, length = other.length) else item
    }
    val name = keep(library.copy(items = items))
    return symbol.copy(localName = name.takeIf { it != "${symbol.source}" })
}

/**
 * Gives the first of the pins of a symbol called [numbers] the place of the second, the second that of the third, and the last that of
 * the first. Refused for symbols that are part of the design more than once, or of other designs.
 */
data class SwapPins(override val path: String, val item: Int, val numbers: List<String>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Swap Pins"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val symbol = draft[item] as? Symbol ?: return Outcome.Refused("The item is not a symbol", listOf(item))
        val project = schematic.settings.project
        if (schematic.hierarchy.showing(path).size > 1) return Outcome.Refused("Several sheets show the symbol", listOf(item))
        if (symbol.instances.any { it.project.isNotEmpty() && it.project != project }) {
            return Outcome.Refused("Other projects use the symbol", listOf(item))
        }
        val pins = draft.file.pinsOf(symbol)
        val chosen = numbers.map { number ->
            pins.find { it.number == number } ?: return Outcome.Refused("The symbol has no pin $number", listOf(item))
        }
        if (chosen.distinct().size < 2) return Outcome.Refused("There are no two pins to swap", listOf(item))
        draft[item] = draft.withPinsMoved(symbol, chosen.indices.associate { chosen[it] to chosen[(it + 1) % chosen.size] })
        draft.settle(listOf(item))
        return null
    }
}

/** A pin of the symbol [item]. */
data class PinOf(val item: Int, val number: String)

/** Gives the label at the first pin the text of that at the second, and so on, and that at the last the text of the first. */
data class SwapPinLabels(override val path: String, val pins: List<PinOf>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Swap Pin Labels"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val items = pins.map { it.item }.distinct()
        draft.missing(items)?.let { return it }
        if (pins.size < 2) return Outcome.Refused("There are no two pins")
        val labels = PinLabels(draft.file)
        val found = pins.map { (item, number) ->
            val symbol = draft[item] as? Symbol ?: return Outcome.Refused("The item is not a symbol", listOf(item))
            labels.of(symbol).find { (pin, _) -> pin.pin?.number == number }?.second ?: return PinLabels.refusal(listOf(item))
        }
        return draft.changeTexts(found.indices.associate { found[it] to found[(it + 1) % found.size].text })
    }
}

/**
 * Gives the labels at the second of some [units] of one part the texts of those at the first, and so on, and those at the first the
 * texts of the last. Labels go together by the places of their pins, from left to right and then down.
 */
data class SwapUnitLabels(override val path: String, val units: List<Int>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Swap Unit Labels"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.missing(units)?.let { return it }
        val symbols = units.map { draft[it] as? Symbol ?: return Outcome.Refused("The item is not a symbol", listOf(it)) }
        if (!schematic.isOnePart(symbols)) return Outcome.Refused("The items are not units of one part", units)
        val all = PinLabels(draft.file)
        val labels = symbols.mapIndexed { i, symbol ->
            all.of(symbol).sortedBy { (pin, _) -> pin.at }.map { (_, label) -> label ?: return PinLabels.refusal(listOf(units[i])) }
        }
        if (labels.any { it.size != labels[0].size }) return Outcome.Refused("The units have different numbers of pins", units)
        val texts = LinkedHashMap<Label, String>()
        labels.forEachIndexed { i, own ->
            val before = labels[(i + labels.size - 1) % labels.size]
            own.forEachIndexed { pin, label -> texts[label] = before[pin].text }
        }
        return draft.changeTexts(texts)
    }

    private fun Schematic.isOnePart(symbols: List<Symbol>): Boolean {
        val place = hierarchy.showing(path).firstOrNull() ?: return false
        val placed = PlacedSymbols(this)
        val first = symbols.firstOrNull() ?: return false
        val library = files[path]?.librarySymbol(first)
        return symbols.distinct().size > 1 && library != null && library.unitCount > 1 && symbols.all { it.source == first.source } &&
            symbols.mapTo(HashSet()) { placed.reference(PlacedSymbol(place, it), withUnit = false) }.size == 1
    }
}

private fun SheetDraft.changeTexts(texts: Map<Label, String>): Outcome.Refused? {
    val handles = near(texts.keys.map { it.at }.fold(Box.EMPTY) { box, at -> box.merged(at) })
        .filter { get(it) in texts }
    refusal(handles)?.let { return it }
    for (handle in handles) {
        val label = get(handle) as Label
        set(handle, label.copy(content = label.content.copy(text = texts.getValue(label))))
    }
    return null
}

/** The labels that are wired to pins on a sheet. */
private class PinLabels(file: SheetFile) {
    private val wiring = SheetWiring.of(file) { it.unit }

    /** The pins of [symbol], each with the label wired to it where there is one, and no other pin. */
    fun of(symbol: Symbol): List<Pair<Connectable, Label?>> = wiring.pinsOf(symbol.id).map { pin ->
        val members = wiring.islands[wiring.islandOf(pin)].members.map(wiring.items::get)
        val label = members.filter { it.kind in LABELS }.singleOrNull()?.item as? Label
        wiring.items[pin] to label.takeIf { members.count { it.kind == Connectable.Kind.PIN } == 1 }
    }

    companion object {
        private val LABELS = setOf(Connectable.Kind.LOCAL_LABEL, Connectable.Kind.GLOBAL_LABEL, Connectable.Kind.HIERARCHICAL_LABEL)

        fun refusal(items: List<Int>) = Outcome.Refused("Each pin has to have one label, and nothing else wired to it", items)
    }
}
