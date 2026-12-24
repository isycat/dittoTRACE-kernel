package dittotrace.schematic

import dittotrace.geometry.Box
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/**
 * What the rule areas of a schematic do to the symbols and sheets that they touch: they leave them out of things, and the
 * directive labels on their edges put them in classes of parts.
 */
class RuleAreas(private val texts: SchematicTexts) {
    private val symbols = texts.symbols
    private val schematic = symbols.schematic

    /** An area on one of the sheets that show it, with the classes that its labels give. */
    private class PlacedArea(val attributes: Attributes, val classes: Set<String>, val region: PolygonSet, val box: Box) {
        fun touches(other: Box): Boolean {
            if (other.isEmpty || !box.intersects(other)) return false
            val corners = other.corners()
            return corners.indices.any { region.collides(Segment(corners[it], corners[(it + 1) % corners.size])) } ||
                region.polygons.any { it.outline.points[0] in other }
        }
    }

    /** What the areas around one thing add up to. */
    private class Effect(val attributes: Attributes, val classes: Set<String>)

    private val ofSymbols = HashMap<Pair<UuidPath, Uuid>, Effect>()
    private val ofSheets = HashMap<UuidPath, Effect>()

    init {
        val drawn = HashMap<String, List<RuleArea>>()
        val under = schematic.hierarchy.places.groupBy { it.parent }
        for (place in schematic.hierarchy.places) {
            val path = place.file ?: continue
            val file = schematic.files[path] ?: continue
            val areas = drawn.getOrPut(path) {
                file.items.items.filterIsInstance<RuleArea>()
            }.ifEmpty { continue }.map { placed(it, place, file) }
            for (item in file.items.items) {
                if (item is Symbol) {
                    val symbol = PlacedSymbol(place, item)
                    effect(areas, texts.extent(symbol))?.let { ofSymbols[place.path to item.id] = it }
                }
            }
            for (below in under[place].orEmpty()) effect(areas, texts.extent(below))?.let { ofSheets[below.path] = it }
        }
    }

    private fun placed(area: RuleArea, place: SheetPlace, file: SheetFile): PlacedArea {
        val line = area.outline.line
        val near = line.box.inflated(EDGE_WIDTH)
        val classes = LinkedHashSet<String>()
        for (item in file.items.items) {
            if (item !is Label || item.kind != Label.Kind.DIRECTIVE || item.at !in near) continue
            if (line.squaredDistanceTo(item.at, outlineOnly = true) > EDGE_WIDTH * EDGE_WIDTH) continue
            item.fields.filter { it.name == CLASS_FIELD }.mapTo(classes) { texts.shown(it.text, TextOwner.OfLabel(place, item)) }
        }
        val varied = if (symbols.variant.isEmpty()) null else area.instances.find { it.path == place.path }?.variants?.get(symbols.variant)
        return PlacedArea(varied?.attributes ?: area.attributes, classes - "", PolygonSet(line), line.box)
    }

    private fun effect(areas: List<PlacedArea>, box: Box): Effect? {
        val around = areas.filter { it.touches(box) }.ifEmpty { return null }
        return Effect(around.fold(Attributes.NONE) { sum, area -> sum + area.attributes }, around.flatMapTo(LinkedHashSet()) { it.classes })
    }

    private fun areasOver(place: SheetPlace) = place.upward.mapNotNull { ofSheets[it.path] }

    /** What a symbol is left out of: itself, with a sheet it is on, or by an area around either. */
    fun attributes(it: PlacedSymbol): Attributes =
        symbols.ownAttributes(it) + (ofSymbols[it.place.path to it.symbol.id]?.attributes ?: Attributes.NONE) + attributes(it.place)

    /** What a sheet is left out of, with those it is on. */
    fun attributes(place: SheetPlace): Attributes = areasOver(place).fold(
        symbols.attributes(place),
    ) { sum, over -> sum + over.attributes }

    /** The classes of parts that a symbol is in by its own fields, by the areas around it and by those around its sheets. */
    fun classes(it: PlacedSymbol): Set<String> {
        val own = it.symbol.fields.filter { field -> field.name == CLASS_FIELD }.map { field ->
            texts.shown(
                TextOwner.OfSymbol(it),
                field,
            )
        }
        val around = ofSymbols[it.place.path to it.symbol.id]?.classes.orEmpty()
        return (own + around + areasOver(it.place).flatMap { over -> over.classes }).filterTo(LinkedHashSet()) { it.isNotEmpty() }
    }

    private companion object {
        const val CLASS_FIELD = "Component Class"

        /** How near the edge of an area a directive label has to be to speak for it. */
        const val EDGE_WIDTH = 5
    }
}
