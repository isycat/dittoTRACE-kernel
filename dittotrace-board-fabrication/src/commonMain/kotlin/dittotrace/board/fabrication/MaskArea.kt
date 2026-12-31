package dittotrace.board.fabrication

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardText
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TextBoxForm
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.addTo
import dittotrace.drawing.dashes
import dittotrace.drawing.isSolid
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.addOval
import dittotrace.geometry.deflate
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.simplify
import dittotrace.geometry.unite
import dittotrace.model.Layer

/**
 * All that is open in the solder mask as one area, without webs that are narrower than the board allows: the openings are grown by
 * half of that, so that close ones flow together, and what is left of them is shrunk back.
 */
internal class MaskArea(private val desk: LayerDesk) {
    private val layer = desk.layer
    private val error = desk.error
    private val growth = desk.facts.board.setup.minMaskWidth / 2 - 1
    private val exact = PolygonSet()
    private val grown = PolygonSet()

    fun area(): PolygonSet {
        val items = ArrayList<PlacedItem>()
        desk.view.forEach { if (it.parent == null) items += it }
        for (item in items) if (item is FootprintItem) add(item)
        for (item in items) if (item is ViaItem || item is TrackItem) addOnLayer(item, desk.margins::mask)
        for (item in items) if (item is DrawnItem && item.item is BoardDrawing) add(item)
        for (item in items) if (item is ZoneItem) add(item)
        grown.simplify()
        if (growth != 0) {
            grown.deflate(growth, CornerStyle.CHAMFERED, error)
            grown.unite(exact)
        }
        grown.fracture()
        return grown
    }

    /** Lets [add] put something into both areas: as it is, and grown. */
    private inline fun addBoth(add: (PolygonSet, Int) -> Unit) {
        if (growth != 0) add(exact, 0)
        add(grown, growth)
    }

    private fun add(footprint: FootprintItem) {
        for (pad in footprint.pads) if (layer in pad.layers) add(pad)
        val options = desk.options
        for (part in footprint.parts) {
            if (part !is DrawnItem || !part.isVisible) continue
            val name = if (part.key.part == ItemKey.Part.FIELD) footprint.item.fields[part.key.index].name else null
            val isShown = when (name) {
                FootprintField.REFERENCE -> options.showsFootprintTexts && options.showsReferences
                FootprintField.VALUE -> options.showsFootprintTexts && options.showsValues
                else -> part.item !is BoardText || (options.showsFootprintTexts && desk.shows(part))
            }
            if (isShown) add(part)
        }
    }

    private fun add(pad: PadItem) {
        val margin = desk.margins.mask(pad, layer)
        val shape = pad.item.stack.shape(layer)
        addBoth { target, more ->
            val clearance = margin + more
            if (clearance >= 0 || shape.kind == PadShape.Kind.CUSTOM) {
                target.add(pad.placed.area(layer, clearance, error, SIDE))
                return@addBoth
            }
            val size = shape.size + Point(2 * clearance, 2 * clearance)
            if (size.x <= 0 || size.y <= 0) return@addBoth
            val own = pad.placed.pad
            val smaller = own.copy(at = pad.placed.at, angle = pad.placed.angle, stack = PadStack(shape.copy(size = size), own.stack.drill))
            target.add(PlacedPad(smaller, Transform()).area(layer, 0, error, SIDE))
        }
    }

    private fun addOnLayer(item: PlacedItem, margin: (PlacedItem, Layer) -> Int) {
        if (layer !in item.layers) return
        val own = margin(item, layer)
        addBoth { target, more -> item.addTo(target, layer, own + more, error, SIDE) }
    }

    private fun add(drawing: DrawnItem) {
        if (layer !in drawing.layers) return
        when (val form = drawing.form) {
            is PictureForm -> Unit
            is GraphicForm -> add(form.graphic)
            is TextBoxForm -> {
                addBoth { target, more -> form.addTextTo(target, more, error, SIDE) }
                val source = form.source
                if (source.hasBorder &&
                    !source.isKnockout
                ) {
                    add(Graphic(Figure.Polygon(Polyline(form.corners, closed = true)), source.border))
                }
            }
            else -> addOnLayer(drawing) { _, _ -> 0 }
        }
    }

    private fun add(graphic: Graphic) {
        if (graphic.stroke.style.isSolid) return addBoth { target, more -> graphic.addTo(target, more, error, SIDE) }
        val dashes = graphic.dashes(desk.options.dashes, error)
        val width = graphic.stroke.width
        addBoth { target, more -> dashes.forEach { target.addOval(it.a, it.b, width + more, error, SIDE, LEAST_SEGMENTS) } }
    }

    private fun add(zone: ZoneItem) {
        if (zone.item.rule != null) return
        val fill = zone.item.fills[layer]?.polygons ?: return
        addBoth { target, more -> target.add(if (more == 0) fill else fill.copy().also { it.inflate(more, CornerStyle.CHAMFERED, error) }) }
    }

    private companion object {
        val SIDE = ErrorSide.OUTSIDE_IN_SIZE
        const val LEAST_SEGMENTS = 8
    }
}
