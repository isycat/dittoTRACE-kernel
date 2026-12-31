package dittotrace.schematic

import dittotrace.model.LibraryId

/** Why a symbol cannot take the place of another in a variant, where both are wired the same way. */
sealed interface SymbolMismatch {
    data class TooFewUnits(val count: Int, val needed: Int) : SymbolMismatch

    data class TooFewBodyStyles(val count: Int, val needed: Int) : SymbolMismatch

    data class MissingPin(val pin: LibraryPin) : SymbolMismatch

    data class ExtraPin(val pin: LibraryPin) : SymbolMismatch

    data class MovedPin(val pin: LibraryPin, val other: LibraryPin) : SymbolMismatch

    data class OtherType(val pin: LibraryPin, val other: LibraryPin) : SymbolMismatch
}

/** What keeps [other] from standing in for this symbol: it needs the same pins, in the same places and of the same types. */
fun LibrarySymbol.mismatchesWith(other: LibrarySymbol): List<SymbolMismatch> = buildList {
    if (other.unitCount < unitCount) add(SymbolMismatch.TooFewUnits(other.unitCount, unitCount))
    if (other.bodyStyles.count < bodyStyles.count) add(SymbolMismatch.TooFewBodyStyles(other.bodyStyles.count, bodyStyles.count))
    val left = other.pins.groupByTo(HashMap()) { Triple(it.number, it.unit, it.bodyStyle) }
    val leftInOrder = other.pins.toMutableList()
    for (pin in pins) {
        val candidates = left[Triple(pin.number, pin.unit, pin.bodyStyle)].orEmpty()
        val match =
            candidates.find { it.at == pin.at && it.type == pin.type } ?: candidates.find { it.at == pin.at } ?: candidates.firstOrNull()
        if (match == null) {
            add(SymbolMismatch.MissingPin(pin))
            continue
        }
        left.getValue(Triple(pin.number, pin.unit, pin.bodyStyle)).remove(match)
        leftInOrder.remove(match)
        if (match.at != pin.at) add(SymbolMismatch.MovedPin(pin, match))
        if (match.type != pin.type) add(SymbolMismatch.OtherType(pin, match))
    }
    leftInOrder.forEach { add(SymbolMismatch.ExtraPin(it)) }
}

/** This with the symbols in its files that its variants put in the place of others. [symbolOf] finds those that are not there yet. */
fun Schematic.withVariantSymbols(symbolOf: (LibraryId) -> LibrarySymbol?): Schematic {
    val found = HashMap<LibraryId, LibrarySymbol?>()
    val changed = files.mapNotNull { (path, file) ->
        val asked = file.items.items.filterIsInstance<Symbol>().flatMap { symbol ->
            symbol.instances.flatMap { it.variants.values }.mapNotNull { it.symbol }.filter { it != symbol.source }
        }
        val missing = asked.distinct().filter { it.toString() !in file.symbols }
        val added = missing.mapNotNull { id -> found.getOrPut(id) { symbolOf(id) }?.let { id.toString() to it.copy(id = id) } }
        if (added.isEmpty()) null else path to file.copy(symbols = file.symbols + added)
    }
    return if (changed.isEmpty()) this else withFiles(files + changed)
}
