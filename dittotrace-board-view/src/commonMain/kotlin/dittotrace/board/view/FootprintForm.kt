package dittotrace.board.view

import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.PlacedFootprint
import dittotrace.board.Zone
import dittotrace.geometry.Box
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.convexHull
import dittotrace.geometry.deflate
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** The room a part needs on one side of the board. */
class Courtyard(val area: PolygonSet, val faults: List<OutlineFault>, val isWhole: Boolean)

/** What a footprint covers as a whole, with [texts] as the board shows them. */
class FootprintForm(val footprint: Footprint, private val texts: BoardTexts) {
    val placed: PlacedFootprint = footprint.placed

    /** What the drawings cover, in their order. */
    val drawings: List<Form?> by lazy(LazyThreadSafetyMode.PUBLICATION) { placed.drawings.map { texts.form(it, footprint) } }

    /** What the texts of the fields cover, whether they are seen or not. */
    val fields: List<TextForm> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        placed.fields.mapIndexed { i, text -> texts.textForm(text, texts.shown(footprint, footprint.fields[i])) }
    }

    val frontCourtyard: Courtyard by lazy(LazyThreadSafetyMode.PUBLICATION) { courtyard(Layer.FRONT_COURTYARD) }
    val backCourtyard: Courtyard by lazy(LazyThreadSafetyMode.PUBLICATION) { courtyard(Layer.BACK_COURTYARD) }

    private fun courtyard(layer: Layer): Courtyard {
        val lines = placed.drawings.filterIsInstance<BoardShape>().filter { it.layer == layer }.map { it.graphic }
        if (lines.isEmpty()) return Courtyard(PolygonSet(), emptyList(), true)
        val outlines = outlinesOf(lines, COURTYARD_ERROR, COURTYARD_REACH)
        if (outlines.isWhole) outlines.area.deflate(COURTYARD_ERROR, CornerStyle.CHAMFERED_ACUTE, COURTYARD_ERROR)
        return Courtyard(outlines.area, outlines.faults, outlines.isWhole)
    }

    /** The box of the copper, the drawings and the texts. */
    val box: Box by lazy(LazyThreadSafetyMode.PUBLICATION) { box(withTexts = true) }

    /** [box] without texts, dimensions and what is drawn on the layers for notes. */
    val boxWithoutTexts: Box by lazy(LazyThreadSafetyMode.PUBLICATION) { box(withTexts = false) }

    private fun BoardItem.isInBox(withTexts: Boolean): Boolean {
        val isNote = this is Dimension || layers.any { it in NOTE_LAYERS }
        return this !is BoardPicture && this !is BoardText && (withTexts || !isNote) && !isPrivate(layers)
    }

    private fun box(withTexts: Boolean): Box {
        var box = Box(footprint.at.x, footprint.at.y, footprint.at.x, footprint.at.y).inflated(LEAST_REACH).merged(placed.padBox)
        placed.drawings.forEachIndexed { i, drawing ->
            if (drawing.isInBox(withTexts)) drawings[i]?.let { box = box.merged(it.box) }
        }
        placed.zones.forEach { zone -> zone.outline?.let { box = box.merged(it.outline.box) } }
        placed.points.forEach { point -> box = box.merged(Box(point.at.x, point.at.y, point.at.x, point.at.y).inflated(point.size / 2)) }
        val isBare = footprint.drawings.isEmpty() && footprint.pads.isEmpty() && footprint.zones.isEmpty()
        return if (withTexts || isBare) box.merged(textBox(isBare) ?: box) else box
    }

    private fun textBox(isBare: Boolean): Box? {
        val boxes = ArrayList<Box>()
        placed.drawings.forEachIndexed { i, drawing ->
            if (drawing is BoardText && !isPrivate(drawing.layers)) drawings[i]?.let { boxes += it.box }
        }
        footprint.fields.forEachIndexed { i, field ->
            val isName = field.name == FootprintField.REFERENCE || field.name == FootprintField.VALUE
            val isSeen = if (isName) field.isVisible || isBare else field.isVisible && field.text.layer !in footprint.privateLayers
            if (isSeen) boxes += fields[i].box
        }
        return boxes.reduceOrNull(Box::merged)
    }

    private fun isPrivate(layers: LayerSet) = layers.any { it in footprint.privateLayers }

    /** The smallest area without a dent that holds the copper and the drawings, or those of [layer] alone. */
    fun hull(layer: Layer? = null): Polyline {
        val parts = PolygonSet()
        placed.drawings.forEachIndexed { i, drawing ->
            val isLeftOut = drawing is BoardPicture || isPrivate(drawing.layers) || (layer != null && layer !in drawing.layers)
            val form = if (isLeftOut) null else drawings[i]
            if (form is TextForm) {
                parts.add(
                    form.hull(0, COARSE_ERROR, ErrorSide.OUTSIDE),
                )
            } else {
                form?.addTo(parts, 0, COARSE_ERROR, ErrorSide.OUTSIDE)
            }
        }
        for (pad in placed.pads) {
            if (layer == null) {
                pad.pad.stack.shapes.keys.forEach { parts.add(pad.area(it, 0, COARSE_ERROR, ErrorSide.OUTSIDE)) }
                parts.add(pad.holeArea(0, COARSE_ERROR, ErrorSide.OUTSIDE))
            } else if (layer in pad.pad.layers) {
                parts.add(pad.area(layer, 0, COARSE_ERROR, ErrorSide.OUTSIDE))
            }
        }
        for (zone in placed.zones) addFills(zone, layer, parts)
        if (parts.isEmpty() &&
            layer == null
        ) {
            parts.add(PolygonSet(Box(footprint.at.x, footprint.at.y, footprint.at.x, footprint.at.y).inflated(BARE_REACH)))
        }
        return if (parts.isEmpty()) Polyline(closed = true) else Polyline(parts.convexHull(), closed = true)
    }

    private fun addFills(zone: Zone, layer: Layer?, parts: PolygonSet) {
        for ((on, fill) in zone.fills) {
            if (layer == null || layer == on) fill.polygons.polygons.forEach { parts.addOutline(it.outline) }
        }
    }

    private companion object {
        const val COURTYARD_ERROR = 5_000
        const val COURTYARD_REACH = 20_000
        const val LEAST_REACH = 250_000
        const val BARE_REACH = 1_000_000
        val NOTE_LAYERS = LayerSet.of(listOf(Layer.COMMENTS, Layer.DRAWINGS, Layer.ECO_1, Layer.ECO_2))
    }
}

/** How far lines that stand for curves may be off where only the rough shape counts. */
internal const val COARSE_ERROR = 20_000
