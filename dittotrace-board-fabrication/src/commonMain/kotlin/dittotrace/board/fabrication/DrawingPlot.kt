package dittotrace.board.fabrication

import dittotrace.board.AlignmentTarget
import dittotrace.board.BoardShape
import dittotrace.board.Dimension
import dittotrace.board.view.BarcodeForm
import dittotrace.board.view.DimensionForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.TableForm
import dittotrace.board.view.TextBoxForm
import dittotrace.board.view.TextForm
import dittotrace.board.view.hatching
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.dashes
import dittotrace.drawing.isSolid
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.fracture
import dittotrace.geometry.hasHoles
import dittotrace.geometry.rotated
import dittotrace.gerber.ApertureFunction
import dittotrace.gerber.ItemAttributes
import dittotrace.model.Layer

/** Puts the drawings and texts of a layer into its file. */
internal class DrawingPlot(private val desk: LayerDesk) {
    private val layer = desk.layer
    private val writer = desk.writer
    private val shapes = desk.shapes

    fun draw(drawing: DrawnItem) {
        if (layer !in drawing.layers) return
        when (val form = drawing.form) {
            is GraphicForm -> drawShape(drawing, form.graphic)
            is TextForm -> draw(form)
            is TextBoxForm -> draw(form, attributes(drawing))
            is TableForm -> draw(form, drawing)
            is DimensionForm -> draw(form, attributes(drawing))
            is BarcodeForm -> draw(form, attributes(drawing))
            else -> (drawing.item as? AlignmentTarget)?.let { draw(it, attributes(drawing)) }
        }
    }

    private fun drawShape(drawing: DrawnItem, graphic: Graphic) {
        val shape = drawing.item as BoardShape
        val hasOpening = layer.isSolderMask && shape.hasMaskOpening && shape.layer.isOuterCopper
        val opening = if (hasOpening) desk.margins.mask(drawing, layer) else null
        val isOutlined = desk.isFabrication && desk.options.unfitted.isOutlined && drawing.parent?.let(desk::isFitted) == false
        if (isOutlined) {
            shapes.draw(graphic.copy(stroke = graphic.stroke.copy(width = OUTLINE_WIDTH), fill = Fill.NONE), attributes(drawing))
        } else {
            val hatching = if (graphic.fill.kind.isHatched) desk.view.hatching(drawing.key)?.area else null
            shapes.draw(graphic, attributes(drawing), opening, hatching)
        }
    }

    /** What is said of the shapes of a drawing. */
    private fun attributes(drawing: DrawnItem): ItemAttributes {
        val part = drawing.footprint?.reference
        val net = desk.netName(drawing)
        val shape = drawing.item as? BoardShape
        return when {
            shape?.layer == Layer.EDGE_CUTS || layer == Layer.EDGE_CUTS -> ItemAttributes(ApertureFunction.PROFILE, part = part)
            !layer.isCopper -> ItemAttributes(part = part)
            part != null -> ItemAttributes(ApertureFunction.ETCHED_COMPONENT, part = part)
            net.isNotEmpty() -> ItemAttributes(ApertureFunction.CONDUCTOR, net = net)
            else -> ItemAttributes(ApertureFunction.NON_CONDUCTOR)
        }
    }

    private val textAttributes = if (layer.isCopper) ItemAttributes(ApertureFunction.NON_CONDUCTOR) else ItemAttributes.NONE

    /** Areas of texts do not say what they are for. */
    private fun fillText(area: PolygonSet) {
        if (area.hasHoles()) area.fracture()
        shapes.fill(area, ItemAttributes.NONE)
    }

    fun draw(text: TextForm) {
        if (text.text.isEmpty()) return
        (writer as? TextTarget)?.words(text.text, text.at, text.format)
        if (text.isKnockout) return fillText(PolygonSet().also { text.addTo(it, 0, desk.error, ErrorSide.INSIDE) })
        val outlines = text.glyphOutlines()
        if (outlines != null) return outlines.forEach { fillText(it.copy()) }
        writer.strokes(text.glyphs.parts.map { (it as ThickSegment).segment }, text.format.penWidth(), textAttributes)
    }

    /** Draws a line through the middle of a [text]. */
    fun strikeOut(text: TextForm) {
        val pen = text.format.penWidth()
        val area = PolygonSet().also { text.addTo(it, 0, COARSE_ERROR, ErrorSide.INSIDE) }
        if (area.isEmpty() || '\n' in text.text) return
        val angle = text.format.angle
        val box = area.rotated(-angle, text.at).box
        val y = ((box.top.toLong() + box.bottom) / 2).toInt()
        val line = Segment(Point(box.left - pen, y).rotated(text.at, angle), Point(box.right + pen, y).rotated(text.at, angle))
        writer.strokes(listOf(line), pen, textAttributes)
    }

    private fun draw(box: TextBoxForm, item: ItemAttributes) {
        drawText(box)
        if (!box.source.hasBorder) return
        shapes.draw(Graphic(Figure.Polygon(Polyline(box.corners, closed = true)), box.source.border), item)
    }

    private fun drawText(box: TextBoxForm) {
        if (box.source.isKnockout) fillText(PolygonSet().also { box.addTextTo(it, 0, desk.error, ErrorSide.INSIDE) }) else draw(box.text)
    }

    private fun draw(table: TableForm, drawing: DrawnItem) {
        table.cells.forEach(::drawText)
        val item = ItemAttributes(part = drawing.footprint?.reference)
        for (line in table.lines) {
            val pieces = if (line.stroke.style.isSolid) listOf(line.segment) else line.stroke.dashes(line.segment, desk.options.dashes)
            writer.strokes(pieces, line.stroke.width, item)
        }
    }

    private fun draw(dimension: DimensionForm, item: ItemAttributes) {
        draw(dimension.text)
        val stroke = Stroke((dimension.source as Dimension).lines.width)
        dimension.segments.forEach { shapes.draw(Graphic(Figure.Segment(it.a, it.b), stroke), item) }
        dimension.ring?.let { shapes.draw(Graphic(Figure.Circle(it.center, it.radius), stroke), item) }
    }

    private fun draw(target: AlignmentTarget, item: ItemAttributes) {
        val stroke = Stroke(target.width)
        val half = target.size / 2
        val inner = target.size / 3
        shapes.draw(Graphic(Figure.Circle(target.at, if (target.isSlanted) half else inner), stroke), item)
        val reaches = if (target.isSlanted) listOf(Point(half, half), Point(half, -half)) else listOf(Point(half, 0), Point(0, half))
        for (reach in reaches) shapes.draw(Graphic(Figure.Segment(target.at - reach, target.at + reach), stroke), item)
    }

    private fun draw(code: BarcodeForm, item: ItemAttributes) {
        val area = PolygonSet().also { code.addTo(it, 0, 0, ErrorSide.INSIDE) }
        area.fracture()
        shapes.fill(area, item)
    }

    private companion object {
        /** How wide parts that are not fitted are outlined. */
        const val OUTLINE_WIDTH = 100_000
        const val COARSE_ERROR = 20_000
    }
}
