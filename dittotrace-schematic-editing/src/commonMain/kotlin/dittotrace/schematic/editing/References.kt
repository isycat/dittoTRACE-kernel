package dittotrace.schematic.editing

import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.mapItems
import dittotrace.schematic.rememberingReferences

/** This with symbols called as [references] say, and what that changes. */
internal fun Schematic.withReferences(references: List<Pair<PlacedSymbol, String>>): NumberingResult.Done {
    val before = PlacedSymbols(this)
    val changed = references.filter { (it, reference) -> it.instance?.reference != reference }
    if (changed.isEmpty()) return NumberingResult.Done(this, emptyList())
    val byFile = changed.groupBy { (it, _) -> it.place.file.orEmpty() }
    var result = this
    for ((path, inFile) in byFile) {
        val byId = inFile.groupBy { (it, _) -> it.symbol.id }
        val first = hierarchy.first(path)?.path
        val file = files.getValue(path).mapItems { item ->
            val own = if (item is Symbol) byId[item.id] else null
            own?.fold(item as Symbol) { symbol, (it, reference) ->
                symbol.withReference(it, reference, settings.project, it.place.path == first)
            } ?: item
        }
        result = result.withFile(path, file)
    }
    result = result.withNumbering(rememberingReferences().settings.numbering).rememberingReferences()
    val after = PlacedSymbols(result)
    val placed = after.all.associateBy { it.symbol.id to it.place.path }
    val changes = changed.map { (it, _) ->
        val symbol = placed.getValue(it.symbol.id to it.place.path)
        ReferenceChange(it.place, it.symbol.id, before.reference(it), after.reference(symbol))
    }
    return NumberingResult.Done(result, changes)
}

/** This called [reference] at the place of [placed]. The field shows what it is called where the file is seen [first]. */
private fun Symbol.withReference(placed: PlacedSymbol, reference: String, project: String, first: Boolean): Symbol {
    val path = placed.place.path
    val changed = instance(path)?.copy(reference = reference, lacksSuffix = false) ?: SymbolInstance(path, reference, unit, project)
    val instances = if (instance(path) == null) instances + changed else instances.map { if (it.path == path) changed else it }
    val shown = if (first) fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(reference) else it } else fields
    return copy(instances = instances, fields = shown)
}
