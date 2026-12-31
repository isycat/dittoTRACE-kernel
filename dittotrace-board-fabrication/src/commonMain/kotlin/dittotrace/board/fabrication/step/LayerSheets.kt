package dittotrace.board.fabrication.step

import dittotrace.board.BoardDrawing
import dittotrace.board.fabrication.LayerDesk
import dittotrace.board.fabrication.MaskArea
import dittotrace.board.fabrication.PlotOptions
import dittotrace.board.fabrication.isFilled
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.DashLengths
import dittotrace.drawing.dashes
import dittotrace.drawing.isSolid
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.addOval
import dittotrace.geometry.intersect
import dittotrace.geometry.simplify
import dittotrace.geometry.simplifyOutlines
import dittotrace.geometry.subtract
import dittotrace.gerber.GerberWriter
import dittotrace.model.Layer
import dittotrace.step.Slab

/** Makes the copper, the print and the solder mask of a board as bodies, within its [outline] and without its [holes]. */
internal class LayerSheets(
    private val book: RuleBook,
    private val space: Space,
    private val heights: BoardHeights,
    private val outline: PolygonSet,
    private val holes: List<DrilledHole>,
) {
    private val view = book.facts.view
    private val error = book.settings.maxError
    private val dashes = DashLengths()
    private val rings = book.facts.connectivity

    /** The tracks, vias and drawings of copper on [layer], and with [zones] what they are filled with; [tracks] is false for only that. */
    fun copper(layer: Layer, tracks: Boolean, zones: Boolean): List<Slab> {
        val area = PolygonSet()
        view.forEach { item ->
            if (layer !in item.layers) return@forEach
            when (item) {
                is ZoneItem -> if (zones && item.item.rule == null) add(item, layer, area)
                is ViaItem -> if (tracks && rings.value.hasRing(item.key, layer)) add(item, layer, area)
                is TrackItem, is DrawnItem -> if (tracks) add(item, layer, area)
                is FootprintItem, is PadItem -> Unit
            }
        }
        return raised(area, layer, heights.copper(layer))
    }

    /** The pads on [layer], which are a little thicker than other copper, so that they are seen over it. */
    fun pads(layer: Layer): List<Slab> {
        val area = PolygonSet()
        view.forEach { item ->
            if (item !is PadItem || layer !in item.layers) return@forEach
            if (item.hole == null || rings.value.hasRing(item.key, layer)) add(item, layer, area)
        }
        val copper = heights.copper(layer)
        return raised(area, layer, padRange(layer, copper))
    }

    private fun padRange(layer: Layer, copper: ClosedFloatingPointRange<Double>) = when (layer) {
        Layer.FRONT_COPPER -> copper.start..copper.endInclusive + MORE
        Layer.BACK_COPPER -> copper.start - MORE..copper.endInclusive
        else -> copper
    }

    /** The copper on the walls of the holes, of vias or of pads. */
    fun barrels(isVia: Boolean): List<Slab> = holes.filter { it.isVia == isVia }.flatMap { hole ->
        hole.barrels().map { space.tube(hole.way, PLATING, it.start, it.endInclusive) }
    }

    fun print(layer: Layer): List<Slab> {
        val area = PolygonSet()
        view.forEach { item -> if (item is DrawnItem && layer in item.layers) add(item, layer, area) }
        val filled = HashSet<Any>()
        view.forEach { if (it is ViaItem && it.item.isFilled(book.facts.board.setup.vias)) filled += it.hole }
        tidy(area)
        area.subtract(gaps(heights.sheet(layer), layer) { it.way !in filled })
        return sheet(area, layer)
    }

    fun mask(layer: Layer): List<Slab> {
        val area = outline.copy()
        area.subtract(MaskArea(LayerDesk(book, layer, PlotOptions(), GerberWriter())).area())
        area.subtract(gaps(heights.sheet(layer), layer) { !it.isVia })
        return sheet(area, layer)
    }

    private fun sheet(area: PolygonSet, layer: Layer): List<Slab> {
        val z = heights.sheet(layer)
        return slabs(area, z..z, isFront = !layer.isBack)
    }

    private fun add(item: PlacedItem, layer: Layer, area: PolygonSet) {
        if (item is DrawnItem) return add(item, area)
        item.addTo(area, layer, 0, error, ErrorSide.INSIDE)
    }

    private fun add(item: DrawnItem, area: PolygonSet) {
        if (!item.isVisible || (item.parent == null && item.item !is BoardDrawing)) return
        val form = item.form
        if (form is PictureForm) return
        if (form !is GraphicForm || form.graphic.stroke.style.isSolid) return form.addTo(area, 0, error, ErrorSide.INSIDE)
        val width = form.graphic.stroke.width
        for (dash in form.graphic.dashes(dashes, error)) area.addOval(dash.a, dash.b, width, error, ErrorSide.INSIDE)
    }

    private fun raised(area: PolygonSet, layer: Layer, range: ClosedFloatingPointRange<Double>): List<Slab> {
        val copper = heights.copper(layer)
        tidy(area)
        area.subtract(gaps((copper.start + copper.endInclusive) / 2, layer) { true })
        return if (range.endInclusive > range.start) slabs(area, range) else emptyList()
    }

    private fun tidy(area: PolygonSet) {
        area.simplify()
        area.simplifyOutlines(SMALL)
        area.simplify()
    }

    /** What the holes that are [wanted] take away at the height [z], or from the outer copper where that is outside of it. */
    private fun gaps(z: Double, layer: Layer, wanted: (DrilledHole) -> Boolean): PolygonSet {
        val inside = if (layer.isCopper) z else z.coerceIn(heights.outside.start + SKIN, heights.outside.endInclusive - SKIN)
        val gaps = PolygonSet()
        for (hole in holes) {
            val radius = (hole.radius(inside) * Space.NANOMETRES).toInt()
            if (radius <= 0 || !wanted(hole)) continue
            val width = if (hole.isSlot) hole.way.width else 2 * radius
            gaps.addOval(hole.way.segment.a, hole.way.segment.b, width, error, ErrorSide.INSIDE)
        }
        gaps.simplify()
        return gaps
    }

    private fun slabs(area: PolygonSet, range: ClosedFloatingPointRange<Double>, isFront: Boolean = true): List<Slab> {
        area.intersect(outline)
        area.simplifyOutlines(TINY)
        return area.polygons.map { space.slab(it, range.start, range.endInclusive, isFront = isFront) }
    }

    private companion object {
        const val MORE = 0.005
        const val SKIN = 1e-4
        const val PLATING = 25_000
        const val SMALL = 3_000
        const val TINY = 50
    }
}
