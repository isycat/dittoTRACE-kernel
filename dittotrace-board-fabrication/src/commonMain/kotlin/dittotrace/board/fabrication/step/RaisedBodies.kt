package dittotrace.board.fabrication.step

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.ExtrudedModel
import dittotrace.board.Pad
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.outlinesOf
import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.addTo
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.addOval
import dittotrace.geometry.rotated
import dittotrace.geometry.scaled
import dittotrace.geometry.simplify
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.step.Paint
import dittotrace.step.PaintedSlab

/** Makes the bodies of parts that are an outline of the footprint raised over the board. */
internal class RaisedBodies(private val space: Space, private val heights: BoardHeights) {
    /** The body of [footprint] as [model] says, and pins from it through the board where there is a gap under it. */
    fun bodies(footprint: FootprintItem, model: ExtrudedModel): List<PaintedSlab> {
        val outline = outline(footprint, model.outline)?.placedAs(model, footprint.item.at) ?: return emptyList()
        val name = footprint.item.reference
        val offset = model.place.offset.z
        val gap = model.gap / Space.NANOMETRES + offset
        val top = gap + (model.height - model.gap) / Space.NANOMETRES * model.place.scale.z
        if (top - gap <= 0) return emptyList()
        val range = if (footprint.item.layer.isBack) {
            heights.outside.start - top..heights.outside.start - gap
        } else {
            heights.outside.endInclusive + gap..heights.outside.endInclusive + top
        }
        val paint = paint(model)
        val bodies = outline.slabs(range).mapTo(ArrayList()) { PaintedSlab(it, "${name}_body", paint) }
        if (bodies.isEmpty() || gap <= 0) return bodies
        val through = if (footprint.item.layer.isBack) {
            heights.outside.start - gap..heights.outside.endInclusive + PIN_REACH - offset
        } else {
            heights.outside.start - PIN_REACH + offset..heights.outside.endInclusive + gap
        }
        fun pins(isPlated: Boolean) = pins(footprint, isPlated).placedAs(model, footprint.item.at).slabs(through)
        pins(isPlated = false).mapTo(bodies) { PaintedSlab(it, "${name}_body", paint) }
        pins(isPlated = true).mapIndexedTo(bodies) { i, slab -> PaintedSlab(slab, "${name}_pin_${i + 1}", PIN) }
        return bodies
    }

    private fun PolygonSet.slabs(range: ClosedFloatingPointRange<Double>) = polygons.map { space.slab(it, range.start, range.endInclusive) }

    private fun paint(model: ExtrudedModel): Paint {
        val color = if (model.color.isUnspecified) COLORS.getValue(model.material) else model.color
        return Paint(color.red, color.green, color.blue, color.alpha)
    }

    /** Pins a little thinner than the holes of [footprint], for those with copper on the wall or for the others. */
    private fun pins(footprint: FootprintItem, isPlated: Boolean): PolygonSet {
        val pins = PolygonSet()
        for (pad in footprint.pads) {
            val hole = pad.placed.hole ?: continue
            if ((pad.item.kind != Pad.Kind.HOLE) != isPlated) continue
            val thinner = checkNotNull(pad.item.stack.drill).size.x / PIN_GAP * 2
            if (hole.width > thinner) pins.addOval(hole.segment.a, hole.segment.b, hole.width - thinner, ERROR, ErrorSide.INSIDE)
        }
        pins.simplify()
        return pins
    }

    private fun PolygonSet.placedAs(model: ExtrudedModel, center: Point): PolygonSet {
        var area = this
        val (offset, scale, rotation) = model.place
        if (rotation.z != 0.0) area = area.rotated(Angle(rotation.z), center)
        if (scale.x != 1.0 || scale.y != 1.0) area = area.scaled(scale.x, scale.y, center)
        val way = Point((offset.x * Space.NANOMETRES).rounded(), (offset.y * Space.NANOMETRES).rounded())
        return if (way == Point.ZERO) area else area.moved(way)
    }

    private fun outline(footprint: FootprintItem, wanted: ExtrudedModel.Outline): PolygonSet? = when (wanted) {
        ExtrudedModel.Outline.PadBox -> padBox(footprint)
        ExtrudedModel.Outline.Automatic ->
            courtyard(footprint) ?: drawn(footprint, Layer.FRONT_FABRICATION) ?: drawn(footprint, Layer.FRONT_SILK) ?: padBox(footprint)
        is ExtrudedModel.Outline.OnLayer -> when (val layer = wanted.layer) {
            Layer.FRONT_COURTYARD, Layer.BACK_COURTYARD -> courtyard(footprint)
            in SIDED -> drawn(footprint, if (layer.isBack) layer.flipped() else layer)
            else -> if (layer.isUserDefined) drawnOn(footprint, layer) else null
        }
    }

    private fun courtyard(footprint: FootprintItem): PolygonSet? {
        val form = footprint.form
        val area = (if (footprint.item.layer.isBack) form.backCourtyard else form.frontCourtyard).area
        return area.takeIf { it.isNotEmpty() }?.copy()?.also { it.simplify() }
    }

    /** What is drawn on the layer [front], or on the one that goes with it on the back where the part is there. */
    private fun drawn(footprint: FootprintItem, front: Layer) =
        drawnOn(footprint, if (footprint.item.layer.isBack) front.flipped() else front)

    /** What the lines of [footprint] on [layer] go around, filled. */
    private fun drawnOn(footprint: FootprintItem, layer: Layer): PolygonSet? {
        val shapes = footprint.form.placed.drawings.filterIsInstance<BoardShape>().filter { it.layer == layer }.map { it.graphic }
        val (closed, open) = shapes.partition { it.figure is Figure.Circle || it.figure is Figure.Rectangle || it.figure is Figure.Polygon }
        val area = if (open.isEmpty()) PolygonSet() else around(open)
        for (shape in closed) area.add(outlinesOf(listOf(shape), ERROR, REACH).area)
        area.simplify()
        return area.takeIf { it.isNotEmpty() }
    }

    /** The area that [lines] go around, or where they do not close, all that is within their outer edges. */
    private fun around(lines: List<Graphic>): PolygonSet {
        val outlines = outlinesOf(lines, ERROR, REACH)
        if (outlines.isWhole && outlines.area.isNotEmpty()) return outlines.area
        val strokes = PolygonSet()
        for (line in lines) line.addTo(strokes, 0, ERROR, ErrorSide.INSIDE)
        strokes.simplify()
        return PolygonSet().also { area -> strokes.polygons.forEach { area.addOutline(it.outline) } }
    }

    /** The upright box around the pads of [footprint] as it was drawn, or around its lines where it has none, turned with it. */
    private fun padBox(footprint: FootprintItem): PolygonSet? {
        val item = footprint.item
        var box = Box.EMPTY
        for (pad in item.pads) {
            for (shape in pad.stack.shapes.values) {
                box = box.merged(Box.ofSize(pad.at - shape.size / 2, shape.size.x.toLong(), shape.size.y.toLong()))
            }
        }
        if (item.pads.isEmpty()) box = item.drawings.filter { it.isOutline }.fold(box) { all, line -> all.merged(ownBox(line)) }
        if (box.width <= 0 || box.height <= 0) return null
        val corners = listOf(box.origin, Point(box.right, box.top), Point(box.right, box.bottom), Point(box.left, box.bottom))
        val line = Polyline(closed = true).also { line -> corners.forEach { line.add(item.transform.apply(it)) } }
        return PolygonSet().also { it.addOutline(line) }
    }

    private val BoardDrawing.isOutline: Boolean get() = this is BoardShape && layer in LINES

    private fun ownBox(drawing: BoardDrawing) = outlineBox((drawing as BoardShape).graphic)

    private fun outlineBox(graphic: Graphic): Box = PolygonSet().also { graphic.addTo(it, 0, ERROR, ErrorSide.INSIDE) }.box

    private companion object {
        const val ERROR = 5_000

        /** Ends that are this close, in nanometres, are joined. */
        const val REACH = 20_000

        /** How far, in millimetres, pins come out on the other side. */
        const val PIN_REACH = 1.0

        /** The part of the hole that is left free on each side of a pin. */
        const val PIN_GAP = 20
        val SIDED = setOf(Layer.FRONT_FABRICATION, Layer.BACK_FABRICATION, Layer.FRONT_SILK, Layer.BACK_SILK)
        val LINES = SIDED + setOf(Layer.FRONT_COURTYARD, Layer.BACK_COURTYARD)
        val PIN = Paint(red = 0.75, green = 0.75, blue = 0.75)
        val COLORS = mapOf(
            ExtrudedModel.Material.PLASTIC to Color(red = 0.2, green = 0.2, blue = 0.2),
            ExtrudedModel.Material.MATTE to Color(red = 0.4, green = 0.4, blue = 0.4),
            ExtrudedModel.Material.METAL to Color(red = 0.7, green = 0.7, blue = 0.7),
            ExtrudedModel.Material.COPPER to Color(red = 0.72, green = 0.45, blue = 0.2),
        )
    }
}
