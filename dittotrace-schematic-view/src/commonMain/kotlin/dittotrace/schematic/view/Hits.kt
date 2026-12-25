package dittotrace.schematic.view

import dittotrace.drawing.Graphic
import dittotrace.drawing.covers
import dittotrace.drawing.isIn
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.hitsSegment
import dittotrace.geometry.squaredDistanceTo
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import dittotrace.schematic.body
import dittotrace.schematic.extent
import dittotrace.schematic.fieldBoxes
import dittotrace.schematic.fieldExtent
import dittotrace.schematic.frame

/** A part of an item that can be picked by itself: one of its fields or pins, by its number in the item. */
sealed interface Part {
    val index: Int

    data class OfField(override val index: Int) : Part

    data class OfPin(override val index: Int) : Part
}

/** How far a curve may be from the lines that stand for it. */
internal const val CURVE_ERROR = 200

/** Whether [p] is on the item itself or, with [tolerance], beside it. Fields of symbols and sheets are parts of their own. */
internal fun SheetView.isHit(item: SchematicItem, p: Point, tolerance: Int): Boolean = when (item) {
    is Line -> if (item.kind == Line.Kind.NOTE) {
        pens.of(item.graphic).covers(p, tolerance, CURVE_ERROR)
    } else {
        hitsSegment(p, item.start, item.end, tolerance + pens.of(item) / 2)
    }
    is Junction -> (tolerance + pens.radius(item)).let { reach -> p.squaredDistanceTo(item.at) <= reach.toLong() * reach }
    is BusEntry -> hitsSegment(p, item.at, item.end, tolerance + pens.of(item) / 2)
    is Drawing -> isHit(item.graphic, p, tolerance)
    is RuleArea -> isHit(item.graphic, p, tolerance)
    is Symbol, is Sheet -> p in shape(item).inflated(tolerance)
    is Label -> p in texts.body(item, place).inflated(tolerance) ||
        texts.fieldBoxes(item, place).any { (_, box) -> p in box.inflated(tolerance) }
    is Group -> false
    else -> p in texts.box(item, place, pens).inflated(tolerance)
}

private fun SheetView.isHit(graphic: Graphic, p: Point, tolerance: Int) = pens.of(graphic).covers(p, tolerance, CURVE_ERROR)

/** The box that a symbol or a sheet is picked by. */
private fun SheetView.shape(item: SchematicItem): Box = when (item) {
    is Symbol -> texts.symbols.body(PlacedSymbol(place, item), withPins = false)
    is Sheet -> item.frame
    else -> Box.EMPTY
}

/** Whether the item is in [area] with a part, or with all of it where [whole]. */
internal fun SheetView.isHit(item: SchematicItem, area: Box, whole: Boolean): Boolean = when (item) {
    is Line -> if (whole) item.start in area && item.end in area else area.intersects(item.start, item.end)
    is Drawing -> pens.of(item.graphic).isIn(area, whole, 0, CURVE_ERROR)
    is RuleArea -> pens.of(item.graphic).isIn(area, whole, 0, CURVE_ERROR)
    is Symbol, is Sheet -> shape(item).let { if (whole) it in area else area.intersects(it) }
    is Group -> false
    else -> texts.box(item, place, pens).let { if (whole) it in area else area.intersects(it) }
}

/** The fields of the item of [handle], and the pins of a sheet, that a pointer at [p] is on. */
fun SheetView.partsAt(handle: Int, p: Point, tolerance: Int = 0): List<Part> {
    fun SchematicTexts.fields(item: SchematicItem): List<Pair<Int, Box>> = when (item) {
        is Symbol -> PlacedSymbol(place, item).let { placed ->
            item.fields.withIndex().filter { it.value.isVisible }.map { (i, field) ->
                i to fieldExtent(field, shown(TextOwner.OfSymbol(placed), field), item.orientation, fonts)
            }
        }
        is Sheet -> schematic.hierarchy[place.path + item.id]?.let { on ->
            item.fields.withIndex().filter { it.value.isVisible }.map { (i, field) ->
                i to
                    fieldExtent(field, shown(on, field), fonts = fonts)
            }
        }.orEmpty()
        is Label -> fieldBoxes(item, place)
        else -> emptyList()
    }
    val item = file.items[handle]
    val pins = if (item is Sheet) item.pins.map { extent(it, pens.style, fonts) } else emptyList()
    return texts.fields(item).filter { (_, box) -> p in box.inflated(tolerance) }.map { (i, _) -> Part.OfField(i) } +
        pins.indices.filter { p in pins[it].inflated(tolerance) }.map { Part.OfPin(it) }
}
