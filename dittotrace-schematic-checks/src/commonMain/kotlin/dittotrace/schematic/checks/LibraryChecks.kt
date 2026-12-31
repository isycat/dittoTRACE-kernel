package dittotrace.schematic.checks

import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import dittotrace.model.StackedPins
import dittotrace.model.matchesWildcards
import dittotrace.model.unescaped
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinMap
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolMismatch
import dittotrace.schematic.SymbolParity
import dittotrace.schematic.mismatchesWith
import dittotrace.schematic.padOf
import dittotrace.schematic.pinMap

/** [Libraries] that remembers what it was asked. */
internal class KnownLibraries(private val source: Libraries) : Libraries {
    private val symbols = HashMap<LibraryId, Lookup<LibrarySymbol>>()
    private val footprints = HashMap<LibraryId, Lookup<Set<String>>>()

    override fun symbol(id: LibraryId): Lookup<LibrarySymbol> = symbols.getOrPut(id) { source.symbol(id) }

    override fun footprint(id: LibraryId): Lookup<Set<String>> = footprints.getOrPut(id) { source.footprint(id) }

    override fun variable(name: String): String? = source.variable(name)
}

/** Checks the symbols of a sheet, and their footprints, against the libraries they are from. */
internal fun SheetScope.checkLibraries() {
    checkFootprintFilters()
    val libraries = design.libraries ?: return
    checkCopies(libraries)
    checkFootprints(libraries)
    checkVariants(libraries)
}

private fun SheetScope.checkCopies(libraries: Libraries) {
    if (!findings.isOn(Check.LIBRARY_SYMBOL_MISSING) && !findings.isOn(Check.LIBRARY_SYMBOL_DIFFERS)) return
    val known = HashMap<Pair<LibraryId, String>, Pair<Check, String>?>()
    for (symbol in symbols) {
        val drawn = design.symbols.drawn(symbol) ?: continue
        val source = symbol.symbol.source
        val (check, text) = known.getOrPut(source to symbol.symbol.libraryName) { copyFault(libraries, source, drawn) } ?: continue
        report(check, symbol.symbol.at, listOf(symbol.symbol.id), Placed.FIRST, text)
    }
}

private fun SheetScope.copyFault(libraries: Libraries, source: LibraryId, drawn: LibrarySymbol): Pair<Check, String>? {
    val library = unescaped(source.library)
    val name = unescaped(source.name)
    val missing = when (val found = libraries.symbol(source)) {
        is Lookup.Found -> {
            val isUnclear = !drawn.joinsPinsOfOneNumber && drawn.pinsOfOneNumber().isNotEmpty()
            if (!findings.isOn(Check.LIBRARY_SYMBOL_DIFFERS) || isUnclear || design.settings.parity.isSame(found.item, drawn)) return null
            return Check.LIBRARY_SYMBOL_DIFFERS to "Symbol '$name' doesn't match copy in library '$library'"
        }
        Lookup.NoLibrary, Lookup.Disabled -> "The current configuration does not include the symbol library '$library'"
        is Lookup.Unreadable -> "The symbol library '$library' was not found at '${found.address}'"
        Lookup.NoItem -> "Symbol '$name' not found in symbol library '$library'"
    }
    return Check.LIBRARY_SYMBOL_MISSING to missing
}

/** The handles, by the paths of their files, of the symbols whose copy differs in what counts for [parity] from the one in its library. */
fun Schematic.outdatedSymbols(libraries: Libraries, parity: SymbolParity = SymbolParity()): Map<String, Set<Int>> {
    val known = KnownLibraries(libraries)
    return files.mapValues { (_, file) ->
        val isOutdated = HashMap<Pair<LibraryId, String>, Boolean>()
        val found = LinkedHashSet<Int>()
        file.items.forEach { handle, item ->
            val copy = (item as? Symbol)?.let(file::librarySymbol) ?: return@forEach
            val differs = isOutdated.getOrPut(item.source to item.libraryName) {
                (known.symbol(item.source) as? Lookup.Found)?.let { parity.isSame(it.item, copy) } == false
            }
            if (differs) found += handle
        }
        found
    }.filterValues { it.isNotEmpty() }
}

/** The footprint a field names, with `_` for what a name may not have in it. */
private fun footprintId(text: String): LibraryId {
    val split = text.indexOf(':')
    val name = text.substring(split + 1).map { if (it in LibraryId.FORBIDDEN) '_' else it }.joinToString("")
    return LibraryId(text.substring(0, maxOf(split, 0)), name)
}

private fun SheetScope.checkFootprints(libraries: Libraries) {
    for (symbol in symbols) {
        val text = design.footprintOf(symbol).ifEmpty { null } ?: continue
        val id = footprintId(text)
        if (findings.isOn(Check.FOOTPRINT_MISSING)) {
            val fault = when (libraries.footprint(id)) {
                is Lookup.Found -> null
                Lookup.NoLibrary, is Lookup.Unreadable ->
                    "The current configuration does not include the footprint library '${id.library}'"
                Lookup.Disabled -> "The footprint library '${id.library}' is not enabled in the current configuration"
                Lookup.NoItem -> "Footprint '${id.name}' not found in library '${id.library}'"
            }
            if (fault != null) report(Check.FOOTPRINT_MISSING, symbol.symbol.at, listOf(symbol.symbol.id), Placed.FIRST, fault)
        }
        if (findings.isOn(Check.PIN_MAP_PIN_WITHOUT_PAD)) checkPads(symbol, id, text, libraries)
    }
}

/** The pads there are, or nothing where they are not known. */
private fun Libraries.padsOf(id: LibraryId): Set<String> = (footprint(id) as? Lookup.Found)?.item.orEmpty()

private fun SheetScope.checkPads(symbol: PlacedSymbol, footprint: LibraryId, name: String, libraries: Libraries) {
    val drawn = design.symbols.drawn(symbol) ?: return
    if (drawn.footprints.isEmpty()) return
    val choice = design.symbols.variantOf(symbol)?.pinMap ?: symbol.symbol.pinMap
    val map = drawn.pinMap(choice, footprint)
    val pads = libraries.padsOf(footprint).ifEmpty { return }
    for (i in wiring.pinsOf(symbol.symbol.id)) {
        val item = wiring.items[i]
        val pin = checkNotNull(item.pin)
        val isWired = pin.type == PinType.NO_CONNECT || pin.type == PinType.FREE || !wiring.isLoose(i)
        val isMapped = choice.padOf(pin.number, map) != null ||
            StackedPins.parse(pin.number).expanded().any { it in pads } || pin.number in pads
        if (isWired && !isMapped) {
            report(Check.PIN_MAP_PIN_WITHOUT_PAD, item, text = "Pin '${pin.number}' is connected but maps to no pad on footprint '$name'")
        }
    }
}

private fun SheetScope.checkFootprintFilters() {
    if (!findings.isOn(Check.FOOTPRINT_FILTERED)) return
    for (symbol in symbols) {
        val filters = design.symbols.drawn(symbol)?.footprintFilters.orEmpty().ifEmpty { null } ?: continue
        val footprint = design.footprintOf(symbol)
        val name = LibraryId.parse(footprint)?.name ?: continue
        if (filters.any { matchesWildcards(it.lowercase(), (if (':' in it) footprint else name).lowercase()) }) continue
        val text = "Assigned footprint ($name) doesn't match footprint filters (${filters.joinToString(" ")})"
        report(Check.FOOTPRINT_FILTERED, symbol.symbol.at, listOf(symbol.symbol.id), Placed.FIRST, text)
    }
}

/** Checks the maps from pins to pads that the symbols of a file have, once for each file. */
internal fun SheetScope.checkPinMaps() {
    if (!isFirstOfFile) return
    for (symbol in symbols) {
        val drawn = design.symbols.drawn(symbol) ?: continue
        if (drawn.pinMaps.isEmpty()) continue
        val numbers = drawn.pins.map { it.number }.toSet()

        fun fault(check: Check, text: String) =
            findings.add(Violation(check, place.path, symbol.symbol.at, listOf(symbol.symbol.id), text, isOfOnePlace = false))
        for (map in drawn.pinMaps) {
            for (pin in map.pads.keys) {
                if (pin !in numbers) fault(Check.PIN_MAP_UNKNOWN_PIN, "Pin map '${map.name}' references unknown symbol pin '$pin'")
            }
            checkSharedPads(drawn, map, numbers) { fault(Check.PIN_MAP_DUPLICATE_PAD, it) }
        }
        val libraries = design.libraries ?: continue
        for (made in drawn.footprints) {
            val map = drawn.pinMaps.find { it.name == made.map } ?: continue
            val pads = libraries.padsOf(made.footprint).ifEmpty { null } ?: continue
            for (pad in map.pads.values.flatMap { StackedPins.parse(it).expanded() }) {
                if (pad in pads) continue
                val text = "Pin map '${map.name}' references pad '$pad' not present on footprint '${made.footprint}'"
                fault(Check.PIN_MAP_UNKNOWN_PAD, text)
            }
        }
    }
}

private inline fun checkSharedPads(symbol: LibrarySymbol, map: PinMap, numbers: Set<String>, report: (String) -> Unit) {
    val pinOf = numbers.filter { it !in map.pads }.associateWithTo(HashMap()) { it }
    for ((pin, stack) in map.pads) {
        for (pad in StackedPins.parse(stack).expanded()) {
            val other = pinOf.getOrPut(pad) { pin }
            if (other == pin || symbol.joinedPins.any { pin in it && other in it }) continue
            report("Symbol pins '$other' and '$pin' both map to pad '$pad'")
        }
    }
}

private fun SheetScope.checkVariants(libraries: Libraries) {
    for (symbol in symbols) {
        for ((variant, choice) in symbol.instance?.variants.orEmpty()) {
            val id = choice.symbol?.takeIf { it != symbol.symbol.source } ?: continue

            fun fault(check: Check, text: String) = report(check, symbol.symbol.at, listOf(symbol.symbol.id), Placed.FIRST, text)
            val other = (libraries.symbol(id) as? Lookup.Found)?.item
            if (other == null) {
                fault(Check.VARIANT_SYMBOL_MISSING, "Variant '$variant': symbol '$id' not found in libraries")
            } else if (findings.isOn(Check.VARIANT_SYMBOL_DIFFERS)) {
                val mismatches = design.symbols.drawn(symbol)?.mismatchesWith(other).orEmpty()
                for (it in mismatches) fault(Check.VARIANT_SYMBOL_DIFFERS, "Variant '$variant', alternate '$id': ${textOf(it)}")
            }
        }
    }
}

private fun textOf(mismatch: SymbolMismatch): String = when (mismatch) {
    is SymbolMismatch.TooFewUnits -> "Candidate has ${mismatch.count} unit(s), base requires ${mismatch.needed}"
    is SymbolMismatch.TooFewBodyStyles -> "Candidate has ${mismatch.count} body style(s), base requires ${mismatch.needed}"
    is SymbolMismatch.MissingPin -> mismatch.pin.run { "Unit $unit, body style $bodyStyle: pin '$number' not found in candidate" }
    is SymbolMismatch.ExtraPin -> mismatch.pin.run { "Unit $unit, body style $bodyStyle: candidate has extra pin '$number'" }
    is SymbolMismatch.MovedPin -> mismatch.pin.run {
        "Unit $unit, body style $bodyStyle: pin '$number' position mismatch " +
            "(${at.x},${at.y}) vs (${mismatch.other.at.x},${mismatch.other.at.y})"
    }
    is SymbolMismatch.OtherType -> mismatch.pin.run {
        "Unit $unit, body style $bodyStyle: pin '$number' type mismatch ('${type.label}' vs '${mismatch.other.type.label}')"
    }
}
