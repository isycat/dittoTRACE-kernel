package dittotrace.pdf

import dittotrace.drawing.Color
import dittotrace.drawing.DashLengths
import dittotrace.drawing.Figure
import dittotrace.drawing.FontSource
import dittotrace.drawing.GlyphSink
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.Markup
import dittotrace.drawing.TextFormat
import dittotrace.drawing.area
import dittotrace.drawing.dashes
import dittotrace.drawing.endingOutlines
import dittotrace.drawing.extentOf
import dittotrace.drawing.isSolid
import dittotrace.drawing.layOutText
import dittotrace.drawing.lines
import dittotrace.drawing.linesOf
import dittotrace.drawing.parseMarkup
import dittotrace.drawing.textBox
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.rotated

/** Draws the shapes and texts of a design on a [page]. Curves that no PDF knows are off by [error] at most. */
class PdfPen(
    val page: PdfPage,
    private val error: Int,
    private val dashes: DashLengths = DashLengths(),
    private val fonts: FontSource = FontSource.NONE,
) {
    /** Draws the inside of [graphic] in the colour [inside], where that is not null, and its line in the colour [line]. */
    fun draw(graphic: Graphic, line: Color, inside: Color?) {
        if (inside != null) {
            page.take(inside)
            page.fill(insideOf(graphic.figure))
        }
        val width = graphic.stroke.width
        if (width < 0) return
        page.take(line)
        val figure = graphic.figure
        // Dashes are as long as the line is wide, so there are none of a line that has no width.
        val isSolid = graphic.stroke.style.isSolid || width == 0
        if (figure is Figure.Circle && isSolid) {
            page.strokeCircle(figure.center, figure.radius.toDouble(), width)
            return
        }
        val path = PdfPath()
        if (isSolid) addLine(graphic, path) else graphic.dashes(dashes, error).forEach(path::add)
        page.stroke(path, width)
        drawEndings(graphic)
    }

    private fun insideOf(figure: Figure): PdfPath = PdfPath().also { path ->
        if (figure is Figure.Circle) path.addCircle(figure.center, figure.radius.toDouble()) else figure.area(error)?.let(path::add)
    }

    private fun addLine(graphic: Graphic, path: PdfPath) = when (val figure = graphic.figure) {
        is Figure.Ellipse -> graphic.lines(error).forEach { path.add(if (it is Polyline) it else figure.curve().toPolyline(error)) }
        else -> graphic.lines(error).forEach { add(it, path) }
    }

    private fun add(shape: Shape, path: PdfPath) = when (shape) {
        is ThickSegment -> path.add(shape.segment)
        is Arc -> path.addArc(shape.center, shape.radius, shape.startAngle, shape.sweep)
        is Polyline -> path.add(shape)
        else -> Unit
    }

    private fun drawEndings(graphic: Graphic) {
        for ((ending, outline) in graphic.endingOutlines()) {
            val path = PdfPath().also { it.add(outline) }
            if (outline.isClosed) page.fill(path)
            val width = if (ending.stroke.width > 0 || outline.isClosed) ending.stroke.width else graphic.stroke.width
            if (width > 0) page.stroke(path, width)
        }
    }

    /** Draws hatching, or whatever else covers just [area]. */
    fun fill(area: PolygonSet, color: Color) {
        page.take(color)
        page.fill(PdfPath().also { it.add(area) })
    }

    /** Draws [text], whose variables are filled in, so that readers can also search it. */
    fun draw(text: String, at: Point, format: TextFormat, color: Color) {
        if (text.isBlank()) return
        page.take(color)
        val strokes = PdfPath()
        val areas = PdfPath()
        format.font(fonts).layOutText(
            text,
            at,
            format,
            object : GlyphSink {
                override fun stroke(points: DoubleArray, size: Int) {
                    for (i in 2 until size step 2) {
                        strokes.add(
                            Segment(Point(points[i - 2].toInt(), points[i - 1].toInt()), Point(points[i].toInt(), points[i + 1].toInt())),
                        )
                    }
                }

                override fun fill(outline: PolygonSet) = areas.add(outline)
            },
        )
        page.stroke(strokes, format.penWidth())
        page.fill(areas)
        writeWords(text, at, format)
    }

    /** Puts the words of a text under its shapes. */
    fun writeWords(text: String, at: Point, format: TextFormat) {
        val font = format.font(fonts)
        val box = textBox(text, at, format.copy(isMirrored = false), fonts)
        val step = (font.interline(format.size.y.toDouble()) * format.lineSpacing).toInt()
        linesOf(text).forEachIndexed { i, line ->
            val width = font.extentOf(line, format.size, format.penWidth(), format.isBold, format.isItalic).x
            val left = when (format.horizontal) {
                HorizontalAlign.LEFT -> box.left
                HorizontalAlign.CENTER -> box.left + ((box.width - width) / 2).toInt()
                HorizontalAlign.RIGHT -> box.right - width
            }
            val start = Point(left, box.top + format.size.y + format.size.y / LINE_ROOM + i * step)
            val placed = (if (format.isMirrored) Point(2 * at.x - start.x, start.y) else start).rotated(at, format.angle)
            page.writeHidden(plain(line, parseMarkup(line)), placed, Point(width, format.size.y), format.angle, format.isMirrored)
        }
    }

    /** The characters of [line] without what stands for bars and small letters. */
    private fun plain(line: String, parts: List<Markup>): String = parts.joinToString("") { part ->
        when (part) {
            is Markup.Run -> line.substring(part.start, part.end)
            is Markup.Group -> plain(line, part.parts)
        }
    }

    private companion object {
        /** The room above a line of text, as a share of the size of its letters. */
        const val LINE_ROOM = 6
    }
}
