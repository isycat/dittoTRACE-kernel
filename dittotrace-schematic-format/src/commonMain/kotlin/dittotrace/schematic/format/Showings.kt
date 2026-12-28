package dittotrace.schematic.format

import dittotrace.drawing.format.Entries
import dittotrace.model.UuidPath
import dittotrace.schematic.Attributes
import dittotrace.schematic.Variant
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

private const val PLACES_KEY = "places"
private const val UNIT = "unit"
private const val LACKS_SUFFIX = "lacks suffix"

/** What an item is where its sheet is shown at [path]: its reference or its page as [name], and more that can differ from place to place. */
internal data class Showing(
    val path: UuidPath,
    val name: String = "",
    val unit: Int = 1,
    val lacksSuffix: Boolean = false,
    val variants: Map<String, Variant> = emptyMap(),
)

/**
 * Writes what an item is at each of the places that its sheet is shown at. The first of [all] speaks for the item, whose [Showing.name]
 * and [Showing.unit] are written by the caller. Only where others differ from it there is a list of the places, and all of them are in it.
 */
internal fun YamlWriter.showings(nameKey: String, all: List<Showing>, own: Attributes) {
    val first = all.firstOrNull() ?: return
    val areVariantsShared = all.all { it.variants == first.variants }
    if (areVariantsShared) variants(first.variants, own)
    if (first.lacksSuffix) flag(LACKS_SUFFIX, true)
    if (all.all { it.copy(path = first.path) == first }) return
    section(PLACES_KEY) {
        for (it in all.sortedBy { it.path }) {
            val key = it.path.toString()
            val hasVariants = !areVariantsShared && it.variants.isNotEmpty()
            if (it.unit == first.unit && it.lacksSuffix == first.lacksSuffix && !hasVariants) {
                text(key, it.name)
                continue
            }
            section(key) {
                text(nameKey, it.name)
                if (it.unit != first.unit) line(UNIT) { whole(it.unit.toLong()) }
                if (it.lacksSuffix != first.lacksSuffix) flag(LACKS_SUFFIX, it.lacksSuffix)
                if (hasVariants) variants(it.variants, own)
            }
        }
    }
}

/** What an item is anywhere, with the path of nowhere, and then what it is at the places that are named. */
internal fun Entries.showings(nameKey: String, name: String, unit: Int, own: Attributes): List<Showing> {
    val variants = take(VARIANTS)?.variants(own).orEmpty()
    val first = Showing(UuidPath(), name, unit, flag(LACKS_SUFFIX), variants)
    val found = arrayListOf(first)
    take(PLACES_KEY)?.entries { key, node ->
        val path = UuidPath.parse(key)
        if (path.toString() != key) node.fail("'$key' is no path of a sheet")
        if (!node.hasEntries) {
            found += first.copy(path = path, name = node.text())
            return@entries
        }
        val entries = Entries(node)
        found += Showing(
            path,
            entries.text(nameKey),
            entries.take(UNIT)?.unit() ?: unit,
            entries.take(LACKS_SUFFIX)?.flag() ?: first.lacksSuffix,
            entries.take(VARIANTS)?.variants(own) ?: variants,
        )
        entries.finish()
    }
    return found
}

internal fun YamlNode.unit(): Int = text().toIntOrNull() ?: fail("'${text()}' is no number of a unit")

/** What this says of each of the places at [paths]: what it says of that itself, or what it says of any. */
internal inline fun <T> List<T>.at(paths: List<UuidPath>, pathOf: (T) -> UuidPath, moved: (T, UuidPath) -> T): List<T> {
    val known = associateBy(pathOf)
    val anywhere = known[UuidPath()]
    return paths.mapNotNull { path -> known[path] ?: anywhere?.let { moved(it, path) } }
}
