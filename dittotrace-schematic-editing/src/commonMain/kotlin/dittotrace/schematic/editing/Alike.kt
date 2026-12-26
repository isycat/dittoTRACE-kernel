package dittotrace.schematic.editing

import dittotrace.model.UuidPath
import dittotrace.model.referencePrefix
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol

/** What items of a schematic can have in common. */
enum class ItemTrait {
    /** What kind of item it is. */
    KIND,
    VALUE,
    FOOTPRINT,

    /** The library symbol that it was placed from. */
    LIBRARY_SYMBOL,

    /** The letters that its reference begins with. */
    PREFIX,

    /** The text of a label. */
    LABEL,
    SHEET,
}

/** An item of a schematic: where it is shown, and its file and handle. */
data class ItemOnSheet(val place: UuidPath, val file: String, val handle: Int)

/** What [item] on the sheet at [place] is by each trait that it has. */
fun traitsOf(item: SchematicItem, place: SheetPlace): Map<ItemTrait, Any> = buildMap {
    put(ItemTrait.KIND, (item as? Line)?.kind ?: (item as? Label)?.kind ?: item::class)
    put(ItemTrait.SHEET, place.path)
    when (item) {
        is Label -> put(ItemTrait.LABEL, item.text)
        is Symbol -> {
            item.field(FieldKind.VALUE)?.let { put(ItemTrait.VALUE, it.text) }
            item.field(FieldKind.FOOTPRINT)?.let { put(ItemTrait.FOOTPRINT, it.text) }
            put(ItemTrait.LIBRARY_SYMBOL, item.source)
            put(ItemTrait.PREFIX, referencePrefix(PlacedSymbol(place, item).baseReference))
        }
        else -> Unit
    }
}

/**
 * Everything that is like the item at [chosen] in all of [traits] and in the fields named [fields], and that itself, such as all resistors
 * of one value. A trait or field that the chosen item has not does not count.
 */
fun Schematic.alike(chosen: ItemOnSheet, traits: Set<ItemTrait>, fields: Set<String> = emptySet()): List<ItemOnSheet> {
    val item = files[chosen.file]?.items?.find(chosen.handle) ?: return emptyList()
    val place = hierarchy[chosen.place] ?: return emptyList()
    val wanted = traitsOf(item, place).filterKeys { it in traits }
    val texts = item.ownFields.filter { it.name in fields }.associate { it.name to it.text }
    if (wanted.isEmpty() && texts.isEmpty()) return listOf(chosen)
    return hierarchy.places.flatMap { at ->
        val file = at.file ?: return@flatMap emptyList()
        val found = ArrayList<ItemOnSheet>()
        files[file]?.items?.forEach { handle, other ->
            val own = other.ownFields.associate { it.name to it.text }
            val isAlike =
                texts.all { (name, text) -> own[name] == text } && traitsOf(other, at).let { has -> wanted.all { has[it.key] == it.value } }
            if (isAlike) found += ItemOnSheet(at.path, file, handle)
        }
        found
    }
}
