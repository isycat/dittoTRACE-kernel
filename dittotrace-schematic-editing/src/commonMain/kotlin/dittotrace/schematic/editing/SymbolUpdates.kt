package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.model.referenceNumber
import dittotrace.model.referencePrefix
import dittotrace.model.withoutNumber
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.FieldUpdate
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinAlternate
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.fixedFirst
import dittotrace.schematic.mapItems
import dittotrace.schematic.pinsOf
import dittotrace.schematic.updatedFrom

/** What a placed symbol is given again when it is drawn from another library symbol, or from the present state of its own. */
data class SymbolUpdate(
    val fields: FieldUpdate = FieldUpdate(),

    /** Whether it is left out of what the library symbol is left out of. */
    val attributes: Boolean = true,

    /** Whether pins go back to their usual use. */
    val alternates: Boolean = false,

    /** Whether the maps of pins to pads are those of the library, and not those that the sheet has. */
    val pinMaps: Boolean = false,

    /** Whether power symbols get the value of the library too, and so their net. */
    val powerValues: Boolean = false,
)

/**
 * Draws symbols from others of a library: those with the handles in [symbols], by the paths of their files. The library symbols
 * have to be [whole][dittotrace.schematic.whole].
 */
data class UpdateSymbols(
    val symbols: Map<String, Map<Int, LibrarySymbol>>,
    val seed: Uuid,
    val update: SymbolUpdate = SymbolUpdate(),

    /** How fields are placed that were placed beside their symbol; null where they stay. */
    val placing: FieldPlacing? = FieldPlacing(),
) : Command<Schematic> {
    override val name get() = "Update Symbols"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        for ((path, chosen) in symbols) {
            val file = design.files[path] ?: return Outcome.Refused("There is no sheet $path")
            refusal(file, chosen)?.let { return it }
        }
        val updated = symbols.entries.fold(design) { result, (path, chosen) ->
            result.withFile(path, updated(result.files.getValue(path), chosen))
        }
        val renamed = if (update.fields.text) updated.withReferences(newReferences(updated)).schematic else updated
        return Outcome.Done(symbols.entries.fold(renamed) { result, (path, chosen) -> placed(result, path, chosen.keys) })
    }

    private fun refusal(file: SheetFile, chosen: Map<Int, LibrarySymbol>): Outcome.Refused? {
        fun those(isWrong: (Symbol, LibrarySymbol) -> Boolean) =
            chosen.filter { (handle, library) -> (file.items.find(handle) as? Symbol)?.let { isWrong(it, library) } != false }.keys
        val missing = those { _, _ -> false }
        if (missing.isNotEmpty()) return Outcome.Refused("Some symbols are not on the sheet", missing.toList())
        val parts = those { _, library -> library.parent != null }
        if (parts.isNotEmpty()) return Outcome.Refused("A new symbol is made from one that is not given", parts.toList())
        val small = those { symbol, library -> (symbol.instances.maxOfOrNull { it.unit } ?: symbol.unit) > library.unitCount }
        return if (small.isEmpty()) null else Outcome.Refused("A new symbol has too few units", small.toList())
    }

    private fun updated(file: SheetFile, chosen: Map<Int, LibrarySymbol>): SheetFile {
        val draft = SheetDraft(file, seed)
        for ((handle, library) in chosen) {
            val symbol = draft[handle] as Symbol
            val old = file.librarySymbol(symbol)
            val new = if (update.pinMaps || old == null) library else library.copy(pinMaps = old.pinMaps, footprints = old.footprints)
            val name = draft.keep(new)
            draft[handle] = symbol.drawnFrom(new, old, draft::newId).copy(localName = name.takeIf { it != "${new.id}" })
        }
        draft.settle(chosen.keys)
        return draft.done().withUsualNames(chosen.keys)
    }

    /** This with the library symbols of [handles] under their own names, where the old ones that had these are gone. */
    private fun SheetFile.withUsualNames(handles: Set<Int>): SheetFile {
        val renamed = handles.map { items[it] as Symbol }.filter { it.localName != null && "${it.source}" !in symbols }
            .distinctBy { it.source }.associate { it.libraryName to "${it.source}" }
        if (renamed.isEmpty()) return this
        val named = mapItems { if (it is Symbol && it.libraryName in renamed) it.copy(localName = null) else it }
        return named.copy(symbols = symbols.entries.associate { (name, symbol) -> (renamed[name] ?: name) to symbol })
    }

    private fun Symbol.drawnFrom(library: LibrarySymbol, old: LibrarySymbol?, newId: () -> Uuid): Symbol {
        val texts = fields.associate { it.kind to it.text }
        val others = library.fields.map { field ->
            val keepsText = field.kind == FieldKind.REFERENCE || (field.kind == FieldKind.VALUE && library.isPower && !update.powerValues)
            if (keepsText) texts[field.kind]?.let(field::withText) ?: field else field
        }
        val oldPins = old?.pins.orEmpty().associateBy { it.number }
        return copy(
            source = library.id,
            attributes = if (update.attributes) library.attributes.copy(isNotFitted = attributes.isNotFitted) else attributes,
            fields = fields.updatedFrom(others, update.fields) { it.copy(at = placed(it.at)) }.fixedFirst(),
            areFieldsAutoplaced = areFieldsAutoplaced && !update.fields.places,
            pins = pinsOf(library) { newId() }.map { (pin, placed) ->
                placed.copy(alternate = if (update.alternates) "" else pin.alternateLike(placed.alternate, oldPins[pin.number]))
            },
            pinMap = if (update.pinMaps) PinMapChoice.DEFAULT else pinMap,
            instances = if (update.pinMaps) {
                instances.map { one ->
                    one.copy(variants = one.variants.mapValues { (_, own) -> own.copy(pinMap = PinMapChoice.DEFAULT) })
                }
            } else {
                instances
            },
        )
    }

    /** The references with the letters of the new symbols, and with their old numbers where these are free. */
    private fun newReferences(design: Schematic): List<Pair<PlacedSymbol, String>> {
        val all = PlacedSymbols(design).all
        val used = all.mapTo(HashSet()) { it.baseReference }
        val ids = symbols.mapValues { (path, chosen) -> chosen.keys.mapTo(HashSet()) { design.files.getValue(path).items[it].id } }
        val renamed = HashMap<Pair<String, String>, String>()
        return all.filter { ids[it.place.file]?.contains(it.symbol.id) == true }.mapNotNull { placed ->
            val library = design.fileAt(placed.place)?.librarySymbol(placed.symbol)?.field(FieldKind.REFERENCE)
            if (library == null || library.text.isEmpty() || !update.fields.isFor(library)) return@mapNotNull null
            val old = placed.baseReference
            val prefix = referencePrefix(library.text)
            val number = referenceNumber(old)
            when {
                referencePrefix(old) == prefix -> null
                number < 0 -> placed to withoutNumber(prefix)
                else -> placed to renamed.getOrPut(old to prefix) {
                    generateSequence(number) { it + 1 }.map { "$prefix$it" }.first(used::add)
                }
            }
        }
    }

    private fun placed(design: Schematic, path: String, chosen: Set<Int>): Schematic {
        val file = design.files.getValue(path)
        val free = chosen.filterTo(HashSet()) { (file.items[it] as Symbol).areFieldsAutoplaced }
        if (placing == null || free.isEmpty() || design.hierarchy.first(path) == null) return design
        return when (val result = PlaceFields(path, free, seed, placing).applyTo(design)) {
            is Outcome.Done -> result.design
            else -> design
        }
    }
}

/** The use of this pin that is called [name], or the one that is like it in what [old] called so; empty for the usual one. */
private fun LibraryPin.alternateLike(name: String, old: LibraryPin?): String {
    if (name.isEmpty() || name == this.name) return ""
    if (name in alternates) return name
    val before: PinAlternate = old?.alternates?.get(name) ?: return ""
    return alternates.values.find { it.type == before.type && it.shape == before.shape }?.name.orEmpty()
}
