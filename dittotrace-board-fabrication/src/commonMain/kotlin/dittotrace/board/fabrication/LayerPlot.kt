package dittotrace.board.fabrication

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.board.TrackArc
import dittotrace.board.ZoneFill
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TextForm
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.rotated
import dittotrace.geometry.toReal
import dittotrace.gerber.ApertureFunction
import dittotrace.gerber.ArcPlace
import dittotrace.gerber.FlashedShape
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.segment
import dittotrace.model.Layer

/** Puts all that is on a layer of a board into its file: drawings and texts first, then pads, vias, tracks and zones. */
internal class LayerPlot(private val desk: LayerDesk) {
    private val layer = desk.layer
    private val writer = desk.writer
    private val drawings = DrawingPlot(desk)
    private val pads = PadPlot(desk)

    fun draw() {
        val items = ArrayList<PlacedItem>()
        desk.view.forEach { if (it.parent == null) items += it }
        items.filterIsInstance<DrawnItem>().filter { it.item is BoardDrawing }.forEach(drawings::draw)
        drawParts(items.filterIsInstance<FootprintItem>())
        items.filterIsInstance<ViaItem>().forEach(::draw)
        writer.endGroup()
        items.filterIsInstance<TrackItem>().forEach(::draw)
        writer.endGroup()
        items.filterIsInstance<ZoneItem>().forEach(::draw)
    }

    private fun drawParts(footprints: List<FootprintItem>) {
        if (desk.options.showsFootprintTexts) footprints.forEach(::drawTexts)
        footprints.forEach(::drawShapes)
        for (footprint in footprints) {
            footprint.pads.forEach(pads::draw)
            if (isCrossedOut(footprint)) crossOut(footprint)
            writer.endGroup()
        }
    }

    private fun drawTexts(footprint: FootprintItem) {
        if (desk.isHidden(footprint)) return
        val fields = footprint.item.fields.zip(footprint.parts.filter { it.key.part == ItemKey.Part.FIELD }.map { it as DrawnItem })
            .filter { (_, text) -> text.isVisible && layer in text.layers }
        fun named(name: String) = fields.find { (field, _) -> field.name == name }?.second
        if (desk.options.showsReferences) named(FootprintField.REFERENCE)?.let { drawText(it, footprint, isReference = true) }
        if (desk.options.showsValues) named(FootprintField.VALUE)?.let { drawText(it, footprint, isReference = false) }
        if (layer == Layer.EDGE_CUTS || layer in footprint.item.privateLayers) return
        val others = fields.filter { (field, _) -> field.name != FootprintField.REFERENCE && field.name != FootprintField.VALUE }
        val texts = footprint.drawings.filter { it.item is BoardText && layer in it.layers }
        for (text in others.map { it.second } + texts) if (desk.shows(text)) drawText(text, footprint, text.isReference)
    }

    private fun drawText(text: DrawnItem, footprint: FootprintItem, isReference: Boolean) {
        drawings.draw(text)
        val isStruck = desk.isFabrication && desk.options.unfitted.isCrossedOut && !desk.isFitted(footprint)
        if (isReference && isStruck) drawings.strikeOut(text.form as TextForm)
    }

    private fun drawShapes(footprint: FootprintItem) {
        if (desk.isHidden(footprint) || layer in footprint.item.privateLayers) return
        for (shape in footprint.drawings) if (shape.item !is BoardText) drawings.draw(shape)
    }

    private fun isCrossedOut(footprint: FootprintItem): Boolean {
        val unfitted = desk.options.unfitted
        val isOwnSide = layer == if (footprint.item.isOnBack) Layer.BACK_FABRICATION else Layer.FRONT_FABRICATION
        return isOwnSide && unfitted.isCrossedOut && !unfitted.isHidden && !desk.isFitted(footprint)
    }

    /** Draws a cross from corner to corner of the room that the part needs. */
    private fun crossOut(footprint: FootprintItem) {
        val angle = footprint.item.transform.rotation
        val center = footprint.item.at
        val courtyard = footprint.form.run { if (footprint.item.isOnBack) backCourtyard else frontCourtyard }.area
        val area = if (courtyard.isEmpty()) PolygonSet(footprint.form.hull()) else courtyard
        val box = area.rotated(-angle, center).box
        fun corner(x: Int, y: Int) = Point(x, y).rotated(center, angle)
        val cross = listOf(
            Segment(corner(box.left, box.top), corner(box.right, box.bottom)),
            Segment(corner(box.right, box.top), corner(box.left, box.bottom)),
        )
        writer.strokes(cross, CROSS_WIDTH)
    }

    private fun draw(via: ViaItem) {
        if (layer !in via.layers || (layer.isCopper && !desk.facts.connectivity.value.hasRing(via.key, layer))) return
        val margin = if (layer.isSolderMask) desk.margins.mask(via, layer) else 0
        val diameter = via.item.width(layer) + 2 * margin
        if (diameter <= 0) return
        val item = if (layer.isCopper) ItemAttributes(ApertureFunction.VIA_PAD, net = desk.netName(via)) else ItemAttributes.NONE
        writer.flash(FlashedShape.Circle(diameter), via.item.at, item)
    }

    private fun draw(track: TrackItem) {
        if (layer !in track.layers) return
        val own = track.item
        val width = own.width + if (layer.isSolderMask) 2 * desk.margins.mask(track, layer) else 0
        val item = if (layer.isCopper) ItemAttributes(ApertureFunction.CONDUCTOR, net = desk.netName(track)) else ItemAttributes.NONE
        val arc = (own as? TrackArc)?.let { Arc(it.start, it.mid, it.end) }
        if (arc == null || arc.isTiny || arc.radius >= Int.MAX_VALUE / 2.0) return writer.segment(Segment(own.start, own.end), width, item)
        writer.arc(ArcPlace(arc.center, arc.radius, arc.startAngle, arc.sweep), width, item)
    }

    private val Arc.isTiny: Boolean
        get() = (mid - start).toReal().length < LEAST_ARC && (mid - end).toReal().length < LEAST_ARC

    private fun draw(zone: ZoneItem) {
        if (zone.item.rule != null || layer !in zone.layers) return
        val fill = zone.item.fills[layer] ?: return
        val net = desk.netName(zone)
        draw(fill, fill.polygons.polygons.indices.filter { it !in fill.islands }, net)
        // Islands join nothing, whatever net the zone is on.
        draw(fill, fill.islands.sortedDescending(), "")
    }

    private fun draw(fill: ZoneFill, polygons: List<Int>, net: String) {
        val item = when {
            !layer.isCopper -> ItemAttributes.NONE
            net.isEmpty() -> ItemAttributes(ApertureFunction.NON_CONDUCTOR)
            else -> ItemAttributes(ApertureFunction.CONDUCTOR, net = net)
        }
        for (i in polygons) writer.region(fill.polygons.polygons[i].outline, item)
        writer.endGroup()
    }

    private companion object {
        /** Arcs shorter than this have no centre to speak of. */
        const val LEAST_ARC = 10.0

        /** The width of lines on the fabrication layers. */
        const val CROSS_WIDTH = 100_000
    }
}

/** The drawings and texts of a footprint, without its fields. */
internal val FootprintItem.drawings: List<DrawnItem>
    get() = parts.filterIsInstance<DrawnItem>().filter { it.key.part == ItemKey.Part.DRAWING }
