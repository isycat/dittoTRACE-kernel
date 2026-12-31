package dittotrace.drawing

import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.fracture
import dittotrace.geometry.hasHoles
import dittotrace.geometry.outline
import dittotrace.maths.rounded

/** The lines of [text]. A line end at the very end does not begin another line, and an empty text has none. */
fun linesOf(text: String): List<String> = text.split('\n').let { if (it.last().isEmpty()) it.dropLast(1) else it }

/** Lays out one [line] with its markup from [at], and returns where its next character would go. */
fun Font.layOutLine(line: String, at: Point, size: Point, style: RunStyle, output: TextOutput = TextOutput.NONE): Point =
    LineLayout(this, line, size, output).layOut(parseMarkup(line), at, style)

private class LineLayout(private val font: Font, private val line: String, private val size: Point, private val output: TextOutput) {
    fun layOut(parts: List<Markup>, at: Point, style: RunStyle): Point = parts.fold(at) { next, part ->
        when (part) {
            is Markup.Run -> font.layOut(TextRun(line, part.start, part.end), next, size, style, output)
            is Markup.Group -> layOut(part.parts, next, style.within(part.kind)).also {
                if (part.kind == Markup.Kind.OVERBAR) drawOverbar(next, it)
            }
        }
    }

    private fun drawOverbar(from: Point, to: Point) {
        val sink = output.sink ?: return
        val trim = size.x * BAR_TRIM
        val rise = size.y * OVERBAR_HEIGHT
        val points = doubleArrayOf(from.x + trim, from.y - rise, to.x - trim, to.y - rise)
        output.placement.place(points, points.size)
        sink.stroke(points, points.size)
    }
}

/** A subscript in a superscript, and a superscript in a subscript, are subscripts. */
private fun RunStyle.within(kind: Markup.Kind): RunStyle = when {
    kind == Markup.Kind.SUBSCRIPT -> copy(script = RunStyle.Script.SUBSCRIPT)
    kind == Markup.Kind.SUPERSCRIPT && script == RunStyle.Script.NONE -> copy(script = RunStyle.Script.SUPERSCRIPT)
    else -> this
}

/** Lays out [text] as [format] says, turned and mirrored about [at]. The pen is not wider for bold text here. */
fun Font.layOutText(text: String, at: Point, format: TextFormat, sink: GlyphSink) {
    val lines = linesOf(text)
    val style = RunStyle(isItalic = format.isItalic)
    val output = TextOutput(Placement(at, format.angle, format.isMirrored), sink)
    lines.zip(linePositions(lines, at, format)) { line, position -> layOutLine(line, position, format.size, style, output) }
}

/** Where the baseline of each line of a text begins, before the text is turned and mirrored. */
internal fun Font.linePositions(lines: List<String>, at: Point, format: TextFormat): List<Point> {
    val size = format.size
    val interline = (interline(size.y.toDouble()) * format.lineSpacing).toInt()
    val height = (size.y * FIRST_LINE_HEIGHT).toInt() + (lines.size - 1) * interline
    val indent = if (isStroke) (format.thickness / PEN_INDENT).toInt() else 0
    var top = size.y
    if (isStroke) top = (top - format.thickness * PEN_RISE).toInt()
    when (format.vertical) {
        VerticalAlign.TOP -> Unit
        VerticalAlign.CENTER -> top -= height / 2
        VerticalAlign.BOTTOM -> top -= height
    }
    val style = RunStyle(isItalic = format.isItalic)
    return lines.mapIndexed { i, line ->
        val width = layOutLine(line, at, size, style).x - at.x
        val x = when (format.horizontal) {
            HorizontalAlign.LEFT -> indent
            HorizontalAlign.CENTER -> -width / 2
            HorizontalAlign.RIGHT -> -(width + indent)
        }
        at + Point(x, top + i * interline)
    }
}

/** How wide and how high a [line] is, with room about it for a pen of this [thickness]. */
fun Font.extentOf(line: String, size: Point, thickness: Int, isBold: Boolean, isItalic: Boolean): Point {
    val bounds = Bounds()
    layOutLine(line, Point.ZERO, size, RunStyle(isItalic, isBold), TextOutput(bounds = bounds))
    val room = if (isStroke) 2 * (thickness * PEN_ROOM).rounded() else 0
    return Point(bounds.box.width.toInt() + room, bounds.box.height.toInt() + room)
}

/**
 * The box of a [text] at [at] before it is turned: of all its lines, or of the one numbered [line] alone. The text must have
 * its variables filled in and its escapes undone.
 */
fun textBox(text: String, at: Point, format: TextFormat, fonts: FontSource = FontSource.NONE, line: Int? = null): Box {
    val font = format.font(fonts)
    val pen = format.penWidth()
    val lines = if (format.isMultiline) linesOf(text) else listOf(text)
    fun extent(of: String) = font.extentOf(of, format.size, pen, format.isBold, format.isItalic)

    val first = lines.getOrElse(line?.takeIf { it in lines.indices } ?: 0) { text }
    val extent = extent(first)
    val fit = (extent.y * BOX_FIT).rounded()
    val interline = (font.interline(format.size.y.toDouble()) * format.lineSpacing).rounded()
    var width = extent.x
    var height = extent.y + if (font.isStroke) fit else 0
    if (line == null && lines.size > 1) {
        for (i in 1 until lines.size) width = maxOf(width, extent(lines[i]).x)
        height += (lines.size - 1) * interline
    }
    if ("~{" in first) height += extent.y / OVERBAR_SHARE
    val before = if (line != null && line in 1 until lines.size) line * interline else 0
    val y = at.y - before - when (format.vertical) {
        VerticalAlign.TOP -> fit
        VerticalAlign.CENTER -> height / 2
        VerticalAlign.BOTTOM -> height - fit
    }
    val x = leftOf(at, width, format)
    return Box.ofCorners(Point(x, y), Point(x + width, y + height))
}

/** Where a text of this [width] begins. */
private fun leftOf(at: Point, width: Int, format: TextFormat): Int {
    val shift = width - if (format.isItalic) (format.size.y * ITALIC_TILT).rounded() else 0
    return when (format.horizontal) {
        HorizontalAlign.LEFT -> if (format.isMirrored) at.x - shift else at.x
        HorizontalAlign.CENTER -> at.x - shift / 2
        HorizontalAlign.RIGHT -> if (format.isMirrored) at.x else at.x - shift
    }
}

/** What a [text] covers: a thick segment for each part of a stroke, or the polygons of its glyphs. */
fun textShape(text: String, at: Point, format: TextFormat, fonts: FontSource = FontSource.NONE): CompoundShape {
    val shapes = mutableListOf<Shape>()
    val pen = format.penWidth()
    val sink = object : GlyphSink {
        override fun stroke(points: DoubleArray, size: Int) {
            for (i in 2 until size step 2) {
                val from = Point(points[i - 2].toInt(), points[i - 1].toInt())
                shapes += ThickSegment(Segment(from, Point(points[i].toInt(), points[i + 1].toInt())), pen)
            }
        }

        override fun fill(outline: PolygonSet) {
            val whole = if (outline.hasHoles()) outline.copy().also { it.fracture() } else outline
            for (i in 0 until whole.outlineCount) shapes += SimplePolygon(whole.outline(i))
        }
    }
    format.font(fonts).layOutText(text, at, format, sink)
    return CompoundShape(shapes)
}

private const val BAR_TRIM = 0.1
private const val OVERBAR_HEIGHT = 1.23
private const val FIRST_LINE_HEIGHT = 1.17
private const val PEN_INDENT = 1.52
private const val PEN_RISE = 0.052

/** A bit more than half the pen on each side, for accents and descenders. */
private const val PEN_ROOM = 1.5
private const val BOX_FIT = 0.17
private const val OVERBAR_SHARE = 6
