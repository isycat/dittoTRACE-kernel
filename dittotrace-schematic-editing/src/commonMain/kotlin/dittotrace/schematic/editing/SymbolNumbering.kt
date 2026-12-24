package dittotrace.schematic.editing

import dittotrace.model.Uuid
import dittotrace.model.withoutNumber
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetPlace

/** What came of numbering symbols. */
sealed interface NumberingResult {
    data class Done(val schematic: Schematic, val changes: List<ReferenceChange>) : NumberingResult

    /** Two sheets show one file and end its references alike, so that no numbers can tell them apart. */
    data class SameSuffix(val first: SheetPlace, val second: SheetPlace) : NumberingResult
}

/** A symbol that got another reference. */
data class ReferenceChange(val place: SheetPlace, val symbol: Uuid, val before: String, val after: String)

/** What to do with the numbers that symbols have when others get theirs. */
enum class OldNumbers {
    /** They stay. */
    KEEP,

    /** All symbols get new ones, and the units of a part stay together. */
    REPLACE,

    /** As [REPLACE], and each symbol starts to look from the number it has. */
    MOVE,
}

/**
 * Gives numbers to [chosen], or to all symbols but those of power where there is no choice. The units of a part get one number,
 * unless they are to be [regrouped] as they stand on the sheets.
 */
fun Schematic.withNumbers(
    chosen: List<PlacedSymbol>? = null,
    old: OldNumbers = OldNumbers.KEEP,
    regrouped: Boolean = false,
): NumberingResult {
    val symbols = PlacedSymbols(this)
    val all = symbols.all.filter { symbols.drawn(it) != null }.map { NumberedSymbol(it, symbols) }
    val wanted = chosen?.mapTo(HashSet()) { it.symbol.id to it.place.path }
    var own = all.filter { if (wanted == null) !it.isPseudo else it.placed.symbol.id to it.placed.place.path in wanted }
    var groups = if (regrouped) {
        emptyList()
    } else {
        own.filter {
            it.hasUnits && !it.isNew
        }.groupBy { it.reference + it.suffix }.values.toList()
    }
    if (old == OldNumbers.REPLACE) groups = groups.filter(::areUnitsOfOne)
    if (!settings.usesReferenceSuffixes) return finish(all, own, groups, old, null)
    sameSuffix(own)?.let { (first, second) -> return NumberingResult.SameSuffix(first, second) }
    val shared = SharedReferences(hierarchy, all)
    own = shared.representatives(own)
    groups = shared.groups(own, groups).filter(::areUnitsOfOne)
    return finish(all, own, groups, old, shared)
}

private fun areUnitsOfOne(group: List<NumberedSymbol>) = group.distinctBy { it.unit }.size == group.size

private fun Schematic.finish(
    all: List<NumberedSymbol>,
    own: List<NumberedSymbol>,
    groups: List<List<NumberedSymbol>>,
    old: OldNumbers,
    shared: SharedReferences?,
): NumberingResult {
    if (old != OldNumbers.KEEP) own.forEach { it.isNew = true }
    val covered = own.mapTo(HashSet()) { if (shared == null) it.key to it.placed.place.path else it.sharedKey }
    val others = all.filter { (if (shared == null) it.key to it.placed.place.path else it.sharedKey) !in covered }
    shared?.markClashes(own, others, groups)
    val numberer = Numberer(settings.numbering, others, shared?.let { it::copies })
    numberer.number(own, groups.flatMap { group -> group.map { it to group } }.toMap(), old == OldNumbers.MOVE)
    return withReferences(own.flatMap { symbol -> (shared?.copies(symbol) ?: listOf(symbol)).map { it.placed to symbol.reference } })
}

/** Two sheets that show a file of [own] with the same suffix. */
private fun Schematic.sameSuffix(own: List<NumberedSymbol>): Pair<SheetPlace, SheetPlace>? {
    val files = own.mapTo(HashSet()) { it.key.file }
    val seen = HashMap<Pair<String, String>, SheetPlace>()
    for (place in hierarchy.places) {
        val file = place.file?.takeIf(files::contains) ?: continue
        seen.put(file to place.referenceSuffix, place)?.let { return it to place }
    }
    return null
}

/**
 * Gives numbers to the symbol [id] that was just placed on the sheets that show [file]. Its copies share a number where
 * references have suffixes that tell them apart; without them, and for symbols of power, each gets its own.
 */
fun Schematic.withNumbersForNew(file: String, id: Uuid): NumberingResult.Done {
    val symbols = PlacedSymbols(this)
    val (own, others) = symbols.all.filter { symbols.drawn(it) != null }.map { NumberedSymbol(it, symbols) }
        .partition { it.key == SymbolKey(file, id) }
    own.forEach { it.isNew = true }
    val suffixes = hierarchy.showing(file).map { it.referenceSuffix }
    val isShared = settings.usesReferenceSuffixes && suffixes.distinct().size == suffixes.size && own.none { it.isPseudo }
    val numberer = Numberer(settings.numbering, others, if (isShared) ::listOf else null)
    if (isShared) {
        own.firstOrNull()?.let { numberer.numberAlone(it, suffixes) }
        return withReferences(own.map { it.placed to own.first().reference })
    }
    own.forEach { numberer.numberAlone(it) }
    return withReferences(own.map { it.placed to it.reference })
}

/** Takes the numbers from [chosen], or from all symbols. */
fun Schematic.withoutNumbers(chosen: List<PlacedSymbol> = PlacedSymbols(this).all): NumberingResult.Done =
    withReferences(chosen.map { it to withoutNumber(it.baseReference) })
