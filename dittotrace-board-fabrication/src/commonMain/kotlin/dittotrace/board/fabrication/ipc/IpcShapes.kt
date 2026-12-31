package dittotrace.board.fabrication.ipc

import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.board.fabrication.PadOutlines
import dittotrace.board.view.TextForm
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.Transform
import dittotrace.geometry.fracture
import dittotrace.geometry.simplify
import dittotrace.gerber.FlashedShape
import dittotrace.maths.rounded
import dittotrace.model.Layer

/** The shapes that the file has once and names wherever they are. */
internal class IpcShapes(private val desk: IpcDesk) {
    private val measure = desk.measure
    private val named = HashMap<Any, String>()

    /** Shapes with a name in the format, such as circles. */
    val standard: IpcNode = IpcNode("DictionaryStandard").set("units", measure.unit)

    /** All others. */
    val special: IpcNode = IpcNode("DictionaryUser").set("units", measure.unit)
    val lines: IpcNode = IpcNode("DictionaryLineDesc").set("units", measure.unit)

    /** What pads of one shape have in common, whatever drill they have. */
    private data class PadKey(val shape: Any, val margin: Point, val isStandard: Boolean)

    /**
     * The shape of [pad] on [layer] with [margin] more on each side, not turned, or null where that leaves nothing. With
     * [isStandard] only the first part of a shape in several parts, which the format knows no name for.
     */
    fun pad(pad: PlacedPad, layer: Layer, margin: Point = Point.ZERO, isStandard: Boolean = false): IpcNode? {
        val own = pad.pad.stack.shape(layer).copy(offset = Point.ZERO)
        val key = PadKey(own, margin, isStandard)
        val name = named[key]
        if (name != null) return reference(name)
        val upright = PlacedPad(pad.pad.copy(at = Point.ZERO, angle = Angle.ZERO, stack = PadStack(own)), Transform())
        fun area(shape: PadShape) =
            PlacedPad(upright.pad.copy(stack = PadStack(shape)), Transform()).area(layer, 0, desk.error, ErrorSide.INSIDE)
        val shape = PadOutlines(layer, desk.error).flashed(upright, margin) ?: return null
        // The format knows no rectangle with corners that are cut off and others that are round.
        val isMixed = shape is FlashedShape.ChamferedRectangle && shape.radius > 0
        val (kind, content) = if (isMixed) "RECTCHAMFERED" to contours(area(own.copy(size = shape.size))) else content(shape)
        return if (content.size == 1 || isStandard) {
            entry(standard, key, kind) { it.children += content.take(1) }
        } else {
            entry(special, key, "UCUSTOM") { it.add("UserSpecial").children += content }
        }
    }

    /** A filled circle about the place where it is put. */
    fun disc(diameter: Int): IpcNode? = if (diameter <= 0) {
        null
    } else {
        entry(standard, FlashedShape.Circle(diameter), "CIRCLE") { it.children += circle(diameter) }
    }

    private fun entry(dictionary: IpcNode, key: Any, kind: String, fill: (IpcNode) -> Unit): IpcNode {
        val isStandard = dictionary === standard
        val name = named.getOrPut(key) {
            val name = "${kind}_${dictionary.children.size + 1}"
            fill(dictionary.add(if (isStandard) "EntryStandard" else "EntryUser", "id" to name))
            name
        }
        return reference(name)
    }

    /** Names of shapes that are not standard begin with a U. */
    private fun reference(name: String) = IpcNode(if (name.startsWith('U')) "UserPrimitiveRef" else "StandardPrimitiveRef").set("id", name)

    private fun circle(diameter: Int) = IpcNode("Circle").set("diameter", measure.length(diameter))

    private fun content(shape: FlashedShape): Pair<String, List<IpcNode>> = when (shape) {
        is FlashedShape.Circle -> "CIRCLE" to listOf(circle(shape.diameter))
        is FlashedShape.Oval -> "OVAL" to listOf(IpcNode("Oval").sized(shape.size))
        is FlashedShape.Rectangle -> "RECT" to listOf(IpcNode("RectCenter").sized(shape.size))
        is FlashedShape.RoundedRectangle -> "ROUNDRECT" to listOf(IpcNode("RectRound").sized(shape.size).rounded(shape.radius))
        is FlashedShape.ChamferedRectangle -> "RECTCHAMFERED" to listOf(chamfered(shape))
        is FlashedShape.Trapezoid -> "TRAPEZOID" to contours(PolygonSet(Polyline(shape.corners, closed = true)))
        is FlashedShape.Area -> "CUSTOM" to contours(shape.polygons)
        is FlashedShape.RegularPolygon -> "CIRCLE" to listOf(circle(shape.diameter))
    }

    private fun IpcNode.sized(size: Point) = set("width", measure.length(size.x)).set("height", measure.length(size.y))

    private fun IpcNode.rounded(radius: Int): IpcNode {
        set("radius", measure.length(radius))
        return cut(ChamferedCorners(topLeft = true, topRight = true, bottomRight = true, bottomLeft = true))
    }

    private fun IpcNode.cut(corners: ChamferedCorners): IpcNode {
        if (corners.topRight) set("upperRight", "true")
        if (corners.topLeft) set("upperLeft", "true")
        if (corners.bottomRight) set("lowerRight", "true")
        if (corners.bottomLeft) set("lowerLeft", "true")
        return this
    }

    private fun chamfered(shape: FlashedShape.ChamferedRectangle): IpcNode {
        val chamfer = maxOf(0, (shape.ratio * minOf(shape.size.x, shape.size.y)).rounded())
        return IpcNode("RectCham").sized(shape.size).set("chamfer", measure.length(chamfer)).cut(shape.chamfered)
    }

    /** Names a line with this [width], and says no more of it here. */
    fun line(width: Int): IpcNode {
        val name = named.getOrPut(Stroke(width)) {
            val name = "LINE_${lines.children.size + 1}"
            lines.add("EntryLineDesc", "id" to name).children += lineDescription(Stroke(width))
            name
        }
        return IpcNode("LineDescRef").set("id", name)
    }

    /** Tells how a line with this [stroke] looks. */
    fun lineDescription(stroke: Stroke): IpcNode {
        val line = IpcNode("LineDesc").set("lineWidth", measure.length(maxOf(0, stroke.width))).set("lineEnd", "ROUND")
        LINE_STYLES[stroke.style]?.let { line.set("lineProperty", it) }
        return line
    }

    /** [area] filled, polygon by polygon. */
    fun contours(area: PolygonSet): List<IpcNode> = area.polygons.filter { it.outline.size >= CORNERS_OF_AREA }.map { polygon ->
        val contour = IpcNode("Contour")
        contour.add("Polygon").add(IpcPath(polygon.outline))
        for (hole in polygon.holes) if (hole.size >= CORNERS_OF_AREA) contour.add("Cutout").add(IpcPath(hole))
        contour
    }

    /** The line round [area], and nothing in it. */
    fun outline(area: PolygonSet, width: Int = 0): IpcNode? {
        val merged = if (area.polygons.size > 1) area.copy().also { it.simplify() } else area
        val polygon = merged.polygons.firstOrNull { it.outline.size >= CORNERS_OF_AREA } ?: return null
        val node = IpcNode("Outline")
        node.add("Polygon").add(IpcPath(polygon.outline))
        node.add(line(width))
        return node
    }

    /** The strokes or areas of [text], or null where there is nothing to see. */
    fun text(text: TextForm): IpcNode? {
        if (text.text.isBlank() && !text.isKnockout) return null
        if (text.isKnockout) return filled(PolygonSet().also { text.addTo(it, 0, desk.error, ErrorSide.INSIDE) })
        val outlines = text.glyphOutlines()
        val parts = if (outlines != null) {
            outlines.flatMap { glyph -> glyph.copy().also { it.fracture() }.polygons.mapNotNull { outline(PolygonSet(it.outline)) } }
        } else {
            joined(text.glyphs.parts.map { (it as ThickSegment).segment }).map { stroke(it, line(text.format.penWidth())) }
        }
        return together(parts)
    }

    /** [area] filled, as one thing. */
    fun filled(area: PolygonSet): IpcNode? = together(contours(area.copy().also { it.fracture() }))

    /** [parts] as one thing, or null where there are none. */
    fun together(parts: List<IpcNode>): IpcNode? = when (parts.size) {
        0 -> null
        1 -> parts.single()
        else -> IpcNode("UserSpecial").also { it.children += parts }
    }

    /** The way of a pen along [points] that draws what [look] says. */
    fun stroke(points: Polyline, look: IpcNode): IpcNode = if (points.size == 2 && !points.isClosed) {
        IpcNode("Line").at(points[0], measure, "startX", "startY").at(points[1], measure, "endX", "endY").also { it.add(look) }
    } else {
        IpcNode("Polyline").also {
            it.add(IpcPath(points))
            it.add(look)
        }
    }

    private companion object {
        const val CORNERS_OF_AREA = 3
        val LINE_STYLES = mapOf(
            LineStyle.DOT to "DOTTED",
            LineStyle.DASH to "DASHED",
            LineStyle.DASH_DOT to "CENTER",
            LineStyle.DASH_DOT_DOT to "PHANTOM",
        )
    }
}

/** Joins [strokes] that begin or end where the one before them does. */
internal fun joined(strokes: List<Segment>): List<Polyline> {
    val lines = ArrayList<ArrayDeque<Point>>()
    for ((a, b) in strokes) {
        val line = lines.lastOrNull()
        when {
            line == null -> lines += ArrayDeque(listOf(a, b))
            a == line.last() -> line.addLast(b)
            b == line.first() -> line.addFirst(a)
            a == line.first() -> line.addFirst(b)
            b == line.last() -> line.addLast(a)
            else -> lines += ArrayDeque(listOf(a, b))
        }
    }
    return lines.map { Polyline(it, closed = false) }
}
