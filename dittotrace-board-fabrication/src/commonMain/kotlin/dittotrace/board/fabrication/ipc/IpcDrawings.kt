package dittotrace.board.fabrication.ipc

import dittotrace.board.AlignmentTarget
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
import dittotrace.drawing.endingOutlines
import dittotrace.drawing.toPolyline
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate

/** Something drawn, which stands [at] a place that its own parts count from. */
internal class IpcDrawing(val node: IpcNode, val at: Point = Point.ZERO)

/** Turns drawings into elements of the file. */
internal class IpcDrawings(private val desk: IpcDesk, private val shapes: IpcShapes) {
    private val measure = desk.measure
    private val named = HashMap<Graphic, String>()

    /** All of [item] in one, or null where there is nothing to see. A circle or rectangle stands at its middle. */
    fun of(item: DrawnItem, isNamed: Boolean = true): IpcDrawing? = when (val form = item.form) {
        is GraphicForm -> graphic(form.graphic, desk.facts.view.hatching(item.key)?.area.takeIf { isNamed }, isNamed)
        is TextForm -> shapes.text(form)?.let(::IpcDrawing)
        is TextBoxForm -> together(textBox(form))
        is TableForm -> together(
            form.cells.mapNotNull(::text) + form.lines.flatMap {
                lines(Graphic(Figure.Segment(it.segment.a, it.segment.b), it.stroke))
            },
        )
        is DimensionForm -> together(listOfNotNull(shapes.text(form.text)) + dimension(form))
        is BarcodeForm -> shapes.filled(PolygonSet().also { form.addTo(it, 0, 0, ErrorSide.INSIDE) })?.let(::IpcDrawing)
        else -> (item.item as? AlignmentTarget)?.let { together(target(it)) }
    }

    private fun together(parts: List<IpcNode>) = shapes.together(parts)?.let(::IpcDrawing)

    private fun text(box: TextBoxForm): IpcNode? = if (box.source.isKnockout) {
        shapes.filled(PolygonSet().also { box.addTextTo(it, 0, desk.error, ErrorSide.INSIDE) })
    } else {
        shapes.text(box.text)
    }

    private fun textBox(box: TextBoxForm) = listOfNotNull(text(box)) + border(box)

    private fun border(box: TextBoxForm): List<IpcNode> =
        if (box.source.hasBorder) lines(Graphic(Figure.Polygon(Polyline(box.corners, closed = true)), box.source.border)) else emptyList()

    private fun dimension(form: DimensionForm): List<IpcNode> {
        val stroke = Stroke((form.source as Dimension).lines.width)
        return form.segments.flatMap { lines(Graphic(Figure.Segment(it.a, it.b), stroke)) } +
            form.ring?.let { lines(Graphic(Figure.Circle(it.center, it.radius), stroke)) }.orEmpty()
    }

    private fun target(target: AlignmentTarget): List<IpcNode> {
        val stroke = Stroke(target.width)
        val half = target.size / 2
        val radius = if (target.isSlanted) half else target.size / 3
        val reaches = if (target.isSlanted) listOf(Point(half, half), Point(half, -half)) else listOf(Point(half, 0), Point(0, half))
        return lines(Graphic(Figure.Circle(target.at, radius), stroke)) +
            reaches.flatMap { lines(Graphic(Figure.Segment(target.at - it, target.at + it), stroke)) }
    }

    /** [graphic] with its [hatching]. With [isNamed] a shape with an inside goes to those that the file has once. */
    fun graphic(graphic: Graphic, hatching: PolygonSet? = null, isNamed: Boolean = true): IpcDrawing? {
        val figure = graphic.figure
        if (hatching != null) {
            return together(lines(graphic.copy(fill = Fill.NONE)) + shapes.contours(hatching.copy().also { it.fracture() }))
        }
        val at = placeOf(figure) ?: return together(lines(graphic))
        // The colours are of no use to those who make the board.
        val fill = if (graphic.fill.kind == Fill.Kind.NONE || graphic.fill.kind.isHatched) Fill.NONE else Fill(Fill.Kind.OUTLINE)
        val key = Graphic(figure.moved(-at), Stroke(graphic.stroke.width, graphic.stroke.style), fill)
        val node = (if (isNamed) named[key]?.let(::reference) else null) ?: drawn(key, isNamed)
        return node?.let { IpcDrawing(it, at) }
    }

    private fun drawn(key: Graphic, isNamed: Boolean): IpcNode? {
        val (kind, parts) = inside(key)
        if (parts.isEmpty()) return null
        val whole = IpcNode("UserSpecial").also { it.children += parts }
        return if (isNamed) reference(entered(key, kind, whole)) else whole
    }

    /** Where a shape with an inside goes, or null where [figure] is just a line. */
    private fun placeOf(figure: Figure): Point? = when (figure) {
        is Figure.Circle -> figure.center
        is Figure.Rectangle -> figure.box.let { Point(middle(it.left, it.right), middle(it.top, it.bottom)) }
        is Figure.Polygon -> Point.ZERO.takeIf { figure.line.isClosed }
        is Figure.Ellipse -> Point.ZERO.takeIf { !figure.isArc }
        else -> null
    }

    /** The name under which the file has [whole] from now on. */
    private fun entered(key: Graphic, kind: String, whole: IpcNode): String {
        val name = "${kind}_${shapes.special.children.size + 1}"
        named[key] = name
        shapes.special.add("EntryUser", "id" to name).add(whole)
        return name
    }

    private fun reference(name: String) = IpcNode("UserPrimitiveRef").set("id", name)

    private fun middle(a: Int, b: Int) = ((a.toLong() + b) / 2).toInt()

    /** The parts of a shape that has an inside, and what such shapes are called. */
    private fun inside(graphic: Graphic): Pair<String, List<IpcNode>> = when (val figure = graphic.figure) {
        is Figure.Circle -> "UCIRCLE" to listOf(circle(graphic, figure))
        is Figure.Rectangle -> "URECT" to listOf(rectangle(graphic, figure))
        else -> "UPOLY" to area(graphic)
    }

    private fun circle(graphic: Graphic, figure: Figure.Circle): IpcNode {
        val isFilled = graphic.fill != Fill.NONE
        val diameter = figure.radius * 2 + if (isFilled) graphic.stroke.width else 0
        return IpcNode("Circle").set("diameter", measure.length(diameter)).also { if (!isFilled) it.outlined(graphic.stroke) }
    }

    private fun rectangle(graphic: Graphic, figure: Figure.Rectangle): IpcNode {
        val more = if (graphic.fill != Fill.NONE) graphic.stroke.width else 0
        val radius = figure.cornerRadius + more / 2
        val node = IpcNode(if (radius > 0) "RectRound" else "RectCenter")
            .set("width", measure.length((figure.box.width + more).toInt()))
            .set("height", measure.length((figure.box.height + more).toInt()))
        if (radius > 0) {
            node.set("radius", measure.length(radius))
            for (corner in CORNERS) node.set(corner, "true")
        }
        if (graphic.fill == Fill.NONE) node.outlined(graphic.stroke)
        return node
    }

    private fun area(graphic: Graphic): List<IpcNode> {
        val line = graphic.figure.toPolyline(desk.error).copy().also { it.isClosed = true }
        if (line.size < CORNERS_OF_AREA) return emptyList()
        val outline = IpcNode("Contour")
        outline.add("Polygon").also {
            it.add(IpcPath(line))
            if (graphic.stroke.width > 0) it.add(shapes.lineDescription(graphic.stroke))
            it.add(hollow())
        }
        if (graphic.fill == Fill.NONE) return listOf(outline)
        return shapes.filled(PolygonSet(line.copy()))?.let { listOf(it, outline) }.orEmpty()
    }

    private fun hollow() = IpcNode("FillDesc").set("fillProperty", "HOLLOW")

    private fun IpcNode.outlined(stroke: Stroke) {
        add(shapes.lineDescription(stroke))
        add(hollow())
    }

    /** The lines of [graphic] where they are, with what is drawn at their ends. */
    fun lines(graphic: Graphic): List<IpcNode> {
        val figure = graphic.figure
        val look = shapes.lineDescription(graphic.stroke)
        val own = when {
            figure is Figure.Segment -> shapes.stroke(Polyline(listOf(figure.start, figure.end)), look)
            figure is Figure.Arc && figure.radius > 0 -> arc(figure, look)
            else -> shapes.stroke(figure.toPolyline(desk.error), look)
        }
        val endings = graphic.endingOutlines().flatMap { (ending, outline) ->
            val width = if (ending.stroke.width > 0 || outline.isClosed) ending.stroke.width else graphic.stroke.width
            val inside = if (outline.isClosed) shapes.contours(PolygonSet(outline)) else emptyList()
            if (width > 0) inside + shapes.stroke(outline, shapes.lineDescription(Stroke(width))) else inside
        }
        return listOf(own) + endings
    }

    private fun arc(arc: Figure.Arc, look: IpcNode): IpcNode {
        val isClockwise = (arc.mid - arc.start).cross(arc.end - arc.start) >= 0
        return IpcNode("Arc").at(arc.start, measure, "startX", "startY").at(arc.end, measure, "endX", "endY")
            .at(arc.center, measure, "centerX", "centerY").set("clockwise", isClockwise.toString()).also { it.add(look) }
    }

    private companion object {
        const val CORNERS_OF_AREA = 3
        val CORNERS = listOf("upperRight", "upperLeft", "lowerRight", "lowerLeft")
    }
}

/** The opening in the solder mask over this graphic, which goes further by [margin] on every side. */
internal fun Graphic.opening(margin: Int, error: Int): List<Graphic> {
    val wanted = stroke.width + 2 * margin
    val open = copy(stroke = stroke.copy(width = maxOf(0, wanted)), fill = if (fill.kind.isHatched) Fill(Fill.Kind.OUTLINE) else fill)
    if (wanted >= 0) return listOf(open)
    return when (val figure = figure) {
        is Figure.Circle -> (figure.radius + wanted / 2).let {
            if (it >
                0
            ) {
                listOf(open.copy(figure = Figure.Circle(figure.center, it)))
            } else {
                emptyList()
            }
        }
        is Figure.Rectangle -> {
            val box = figure.box.inflated(wanted / 2)
            val isGone = figure.box.width <= -wanted || figure.box.height <= -wanted
            val radius = maxOf(0, figure.cornerRadius + wanted / 2)
            if (isGone) {
                emptyList()
            } else {
                listOf(
                    open.copy(figure = Figure.Rectangle(Point(box.left, box.top), Point(box.right, box.bottom), radius)),
                )
            }
        }
        is Figure.Polygon -> {
            val area = PolygonSet(figure.line.copy().also { it.isClosed = true })
            area.inflate(wanted / 2, CornerStyle.ROUNDED, error)
            area.polygons.map { open.copy(figure = Figure.Polygon(it.outline)) }
        }
        else -> listOf(open)
    }
}

/** What a text or text box says, or null for other drawings. */
internal val DrawnItem.words: String? get() = when (val form = form) {
    is TextForm -> form.text
    is TextBoxForm -> form.text.text
    else -> null
}
