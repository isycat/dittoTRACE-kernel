package dittotrace.schematic.editing

import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.hasDifferentUnits
import dittotrace.schematic.partSuffix

/** A reference without what its sheet adds to it, or the other sheet whose suffix it ends in. */
sealed interface BaseReference {
    data class Found(val base: String) : BaseReference

    data class OfOtherSheet(val place: SheetPlace) : BaseReference
}

/** The reference to keep for [placed] when a person types [text] for it, with the suffix of the sheet or without. */
fun PlacedSymbols.baseReference(placed: PlacedSymbol, text: String): BaseReference {
    val suffixes = setOf(suffixOf(placed.place), partSuffix(placed)).filter { it.isNotEmpty() }
    val known = placed.instance?.reference
    if (known != null && (text == known || suffixes.any { text == known + it })) return BaseReference.Found(known)

    fun ends(suffix: String) = suffix.isNotEmpty() && text.length > suffix.length && text.endsWith(suffix)
    val own = suffixes.filter(::ends).maxOfOrNull { it.length } ?: 0
    val other = placed.place.file?.let(schematic.hierarchy::showing).orEmpty()
        .filter { it.path != placed.place.path && ends(suffixOf(it)) }.maxByOrNull { suffixOf(it).length }
    if (other != null && suffixOf(other).length > own) return BaseReference.OfOtherSheet(other)
    return BaseReference.Found(text.dropLast(own))
}

private fun PlacedSymbols.suffixOf(place: SheetPlace) = if (schematic.settings.usesReferenceSuffixes) place.referenceSuffix else ""

/** This with [base] as the reference of [placed], and of its copies on other sheets where these share one. */
fun Schematic.withReference(placed: PlacedSymbol, base: String): NumberingResult.Done =
    withReferences(PlacedSymbols(this).sharing(placed).map { it to base })

/** This with new references for symbols, and for their copies on other sheets where these share one. */
fun Schematic.withBoardReferences(references: List<Pair<PlacedSymbol, String>>): Schematic {
    val symbols = PlacedSymbols(this)
    return withReferences(references.flatMap { (placed, base) -> symbols.sharing(placed).map { it to base } }).schematic
}

private fun PlacedSymbols.sharing(placed: PlacedSymbol): List<PlacedSymbol> {
    val isShared = schematic.settings.usesReferenceSuffixes && !hasDifferentUnits(placed.symbol)
    if (!isShared) return listOf(placed)
    return schematic.hierarchy.showing(placed.place.file.orEmpty()).map { PlacedSymbol(it, placed.symbol) }
}

/** What a board asks a symbol to be called. */
data class BoardReference(val placed: PlacedSymbol, val reference: String)

/** What becomes of a [BoardReference]. */
sealed interface BoardReferenceResult {
    data class Accepted(val base: String) : BoardReferenceResult

    /** The reference does not end in the [suffix] of the symbol's sheet. */
    data class LacksSuffix(val suffix: String) : BoardReferenceResult

    /** Not all units and sheets that share the reference can have the new one. */
    data object NotForAll : BoardReferenceResult
}

/**
 * The references for the schematic that make symbols be called as a board has them. Where one cannot be, the others of its part
 * and its copies keep theirs too.
 */
fun PlacedSymbols.baseReferences(asked: List<BoardReference>): List<BoardReferenceResult> {
    fun key(it: BoardReference): SymbolKey? {
        val isShared = schematic.settings.usesReferenceSuffixes && !hasDifferentUnits(it.placed.symbol)
        return if (isShared) SymbolKey(it.placed.place.file.orEmpty(), it.placed.symbol.id) else null
    }
    val keys = asked.map(::key)
    val first = HashMap<SymbolKey, String>()
    val refused = ArrayDeque<Int>()
    val results = asked.mapIndexed { i, one ->
        val suffix = partSuffix(one.placed)
        if (!one.reference.endsWith(suffix) || one.reference.length <= suffix.length) {
            refused += i
            BoardReferenceResult.LacksSuffix(suffix)
        } else {
            val base = one.reference.removeSuffix(suffix)
            if (keys[i]?.let { key -> first.getOrPut(key) { base } != base } == true) refused += i
            BoardReferenceResult.Accepted(base)
        }
    }
    val byKey = asked.indices.groupBy { keys[it] }
    val byReference = asked.indices.groupBy { asked[it].reference }
    val isRefused = BooleanArray(asked.size)
    while (refused.isNotEmpty()) {
        val i = refused.removeFirst()
        if (isRefused[i]) continue
        isRefused[i] = true
        refused += byReference.getValue(asked[i].reference)
        if (keys[i] != null) refused += byKey.getValue(keys[i])
    }
    return results.mapIndexed { i, result ->
        if (isRefused[i] && result is BoardReferenceResult.Accepted) BoardReferenceResult.NotForAll else result
    }
}
