package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.TextQuery
import dittotrace.model.UuidPath
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol

/** Where to look for a text. */
data class SearchScope(
    /** Only on the sheet at this path, or on all where it is null. */
    val sheet: UuidPath? = null,
    /** Only these items, by the path of their file and their handle, such as those that are picked. */
    val items: Set<Pair<String, Int>>? = null,
    /** Only in fields of these names, as `Value` or `Footprint`; null for all texts. */
    val fields: Set<String>? = null,
    val findsHiddenFields: Boolean = true,
    /** Whether the names and numbers of the pins of symbols are looked through too. */
    val findsPins: Boolean = false,
)

/** A [text] in which something was found, at [ranges] of it. */
data class FoundText(
    /** The sheet it is on. An item of a sheet that is shown in many places is found once for each. */
    val place: UuidPath,
    val file: String,
    val handle: Int,
    /** Where in the item it is; null for a pin of a symbol, which only the library can change. */
    val spot: TextSpot?,
    val text: String,
    val ranges: List<IntRange>,
)

/** All texts that [query] finds something in, sheet by sheet. References are what they are on the sheet. */
fun Schematic.find(query: TextQuery, scope: SearchScope = SearchScope()): List<FoundText> =
    hierarchy.places.filter { scope.sheet == null || it.path == scope.sheet }.flatMap { place ->
        val path = place.file ?: return@flatMap emptyList()
        val found = ArrayList<FoundText>()
        files[path]?.items?.forEach { handle, item ->
            if (scope.items != null && path to handle !in scope.items) return@forEach
            for ((spot, text) in searched(item, place, scope)) {
                val ranges = query.find(text)
                if (ranges.isNotEmpty()) found += FoundText(place.path, path, handle, spot, text, ranges)
            }
        }
        found
    }

private fun Schematic.searched(item: SchematicItem, place: SheetPlace, scope: SearchScope): List<Pair<TextSpot?, String>> {
    val texts = item.texts().filter { (spot, _) -> isSearched(item, spot, scope) }.map { (spot, text) ->
        spot to if (item is Symbol && item.fieldKind(spot) == FieldKind.REFERENCE) PlacedSymbol(place, item).baseReference else text
    }
    if (!scope.findsPins || scope.fields != null || item !is Symbol) return texts
    val pins = fileAt(place)?.librarySymbol(item)?.pins.orEmpty().filter { it.bodyStyle == 0 || it.bodyStyle == item.bodyStyle }
    return texts + pins.flatMap { listOf(it.name, it.number) }.distinct().map { null to it }
}

private fun isSearched(item: SchematicItem, spot: TextSpot, scope: SearchScope): Boolean {
    val field = if (spot.kind == TextSpot.Kind.FIELD) item.ownFields[spot.index] else null
    if (field == null) return scope.fields == null
    return (scope.fields == null || field.name in scope.fields) && (scope.findsHiddenFields || field.isVisible)
}

/**
 * Puts [new] in the place of what [query] finds in the texts [found]. References are left alone unless [replacesReferences], as symbols
 * are known by them; names of the files of sheets always are.
 */
data class ReplaceTexts(val query: TextQuery, val new: String, val found: List<FoundText>, val replacesReferences: Boolean = false) :
    Command<Schematic> {
    override val name get() = "Replace"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        val byFile = found.filter { it.spot != null }.groupBy { it.file }
        val gone = byFile.filter { (path, spots) -> spots.any { design.files[path]?.items?.find(it.handle) == null } }
        if (gone.isNotEmpty()) return Outcome.Refused("Some items are not on their sheets")
        val locked = found.filter { it.spot != null && design.item(it)?.isLocked == true }.map { it.handle }.distinct()
        if (locked.isNotEmpty()) return Outcome.Refused("Some items are locked", locked)
        val changed = byFile.entries.fold(design) { now, (path, spots) -> now.withReplaced(path, spots) }
        return Outcome.Done(if (replacesReferences) changed.withNewReferences() else changed)
    }

    private fun Schematic.item(at: FoundText): SchematicItem? = files[at.file]?.items?.find(at.handle)

    private fun Schematic.withReplaced(path: String, spots: List<FoundText>): Schematic {
        val file = files.getValue(path)
        val items = file.items.edited {
            for ((handle, here) in spots.groupBy { it.handle }) {
                val old = file.items[handle]
                val new = here.mapNotNull { it.spot }.distinct().filter { old.fieldKind(it) !in KEPT }.fold(old) { item, spot ->
                    val text = item.texts().first { it.first == spot }.second
                    item.withText(spot, query.replace(text, new))
                }
                if (new != old) set(handle, new)
            }
        }
        return if (items === file.items) this else withFile(path, file.copy(items = items))
    }

    private fun Schematic.withNewReferences(): Schematic {
        val places = hierarchy.places.associateBy { it.path }
        val news = found.mapNotNull { at ->
            val symbol = item(at) as? Symbol ?: return@mapNotNull null
            if (at.spot == null || symbol.fieldKind(at.spot) != FieldKind.REFERENCE) return@mapNotNull null
            val placed = PlacedSymbol(places[at.place] ?: return@mapNotNull null, symbol)
            placed to query.replace(placed.baseReference, new)
        }
        return if (news.isEmpty()) this else withBoardReferences(news)
    }

    private companion object {
        val KEPT = setOf(FieldKind.REFERENCE, FieldKind.SHEET_FILE)
    }
}
