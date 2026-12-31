package dittotrace.outlinefont

import dittotrace.drawing.Font
import dittotrace.drawing.GlyphSink
import dittotrace.drawing.Placement
import dittotrace.drawing.RunStyle
import dittotrace.drawing.TextOutput
import dittotrace.drawing.TextRun
import dittotrace.geometry.Bezier
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.QuadraticBezier
import dittotrace.geometry.RealPoint
import dittotrace.geometry.rounded
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/** The grid that glyphs are laid out on: so many steps are the height of the letters. */
private const val EM = 1433
private const val FINE_STEPS = 16
private const val PIXEL = 4

/** Letters are this much larger than the font has them for the size of a text, so that capitals are as high as those of strokes. */
private const val ENLARGED = 1.4
private const val SCRIPT_SIZE = 0.64
private const val SCRIPT_EM = 917
private const val SUBSCRIPT_DROP = 0.25 * ENLARGED
private const val SUPERSCRIPT_DROP = -0.45 * ENLARGED
private const val TAB_WIDTH = 4 * 0.6
private const val TILT_DEGREES = 12.0
private const val CURVE_ERROR = 2.0
private const val INTERLINE = 1.68

/**
 * Text drawn with the outlines of a [face]. Where a text is bold or italic and the font is not, [isThickened] and [isTilted] make up
 * for it.
 */
class OutlineFont(
    override val name: String,
    private val face: FontFace,
    private val isThickened: Boolean = false,
    private val isTilted: Boolean = false,
) : Font {
    override val isStroke: Boolean get() = false

    /** A closed line on the grid with y going up, its corners in turn, and whether it bounds a hole. */
    private class Contour(val points: DoubleArray, val isHole: Boolean)

    /** Set as a whole, so that threads that draw at once at worst work out a glyph twice. */
    private var known: Map<Int, List<Contour>?> = emptyMap()

    override fun interline(height: Double): Double = height * INTERLINE

    /** The size of a text whose lines take up [height] in a program that counts from the top of the font to its bottom. */
    fun sizeForCell(height: Double): Double = height * face.unitsPerEm / face.cellHeight / ENLARGED

    override fun layOut(run: TextRun, at: Point, size: Point, style: RunStyle, output: TextOutput): Point {
        var place = at
        var from = run.start
        while (from <= run.end) {
            val tab = run.text.indexOf('\t', from).takeIf { it in from until run.end } ?: run.end
            if (tab > from) place = layOutPiece(TextRun(run.text, from, tab), place, size, style, output)
            if (tab < run.end) {
                val width = maxOf((size.x * TAB_WIDTH).toInt(), 1)
                place = Point(place.x + width - (place.x - output.placement.origin.x) % width, place.y)
            }
            from = tab + 1
        }
        if (run.start == run.end) output.bounds?.add(at, at)
        return place
    }

    /** Lays out a run without tabs. */
    private fun layOutPiece(run: TextRun, at: Point, size: Point, style: RunStyle, output: TextOutput): Point {
        val isScript = style.script != RunStyle.Script.NONE
        val em = if (isScript) SCRIPT_EM else EM
        val drop = when (style.script) {
            RunStyle.Script.NONE -> 0.0
            RunStyle.Script.SUBSCRIPT -> SUBSCRIPT_DROP
            RunStyle.Script.SUPERSCRIPT -> SUPERSCRIPT_DROP
        }
        val scaleX = size.x * ENLARGED / EM
        val scaleY = size.y * ENLARGED / EM
        val pen = output.sink?.let { GlyphPlacer(it, output.placement, if (isScript) SCRIPT_SIZE else 1.0, scaleX, scaleY) }
        val baseline = at.y + size.y * SCRIPT_SIZE * drop
        var column = 0
        for (glyph in face.shape(run)) {
            val advance = steps(glyph.advance, em)
            if (pen != null) {
                val x = at.x + (column + steps(glyph.offsetX, em)) * scaleX
                pen.draw(contours(glyph.id) ?: missing(advance, em), x, baseline - steps(glyph.offsetY, em) * scaleY)
            }
            column = (column + advance).toInt()
        }
        val next = Point((at.x + column * scaleX).toInt(), at.y)
        output.bounds?.let { bounds ->
            bounds.add(at, Point(at.x, (at.y - ceil(steps(face.ascent, em) / PIXEL).toInt() * PIXEL * scaleY).toInt()))
            bounds.add(at, Point(next.x, (at.y - floor(steps(face.descent, em) / PIXEL).toInt() * PIXEL * scaleY).toInt()))
        }
        return next
    }

    private fun steps(units: Int, em: Int): Double {
        val rounding = 0.5
        return floor(units.toDouble() * em * FINE_STEPS / face.unitsPerEm + rounding) / FINE_STEPS
    }

    private class GlyphPlacer(
        private val sink: GlyphSink,
        private val placement: Placement,
        private val size: Double,
        private val scaleX: Double,
        private val scaleY: Double,
    ) {
        fun draw(contours: List<Contour>, x: Double, y: Double) {
            if (contours.isEmpty()) return
            val glyph = PolygonSet()
            val holes = ArrayList<Polyline>()
            for (contour in contours) {
                val points = DoubleArray(contour.points.size) { i ->
                    if (i % 2 == 0) x + contour.points[i] * size * scaleX else y - contour.points[i] * size * scaleY
                }
                placement.place(points, points.size)
                val line = PointList(points.size / 2)
                for (i in points.indices step 2) line.add(RealPoint(points[i], points[i + 1]).rounded())
                val shape = Polyline(line, closed = true)
                if (contour.isHole) holes += shape else glyph.addOutline(shape)
            }
            for (hole in holes) {
                val around = glyph.polygons.indexOfFirst { it.outline.contains(hole[0]) }
                if (around < 0) glyph.addOutline(hole) else glyph.addHole(hole, around)
            }
            sink.fill(glyph)
        }
    }

    private fun contours(glyph: Int): List<Contour>? {
        val now = known
        if (glyph in now) return now[glyph]
        val pen = Flattener(EM.toDouble() / face.unitsPerEm, if (isTilted) TILT else 0.0)
        val drawn = if (face.draw(glyph, pen)) pen.contours() else null
        known = now + (glyph to drawn)
        return drawn
    }

    /** Turns curves into lines, and tells what is a hole by which way round it goes. */
    private inner class Flattener(private val scale: Double, tilt: Double) : GlyphPen {
        private val slope = sin(tilt)
        private val width = cos(tilt)
        private val lines = ArrayList<MutableList<RealPoint>>()
        private var last = RealPoint(0.0, 0.0)

        private fun point(x: Double, y: Double) = RealPoint((x * width + y * slope) * scale, y * scale)

        private fun add(p: RealPoint) {
            val line = lines.lastOrNull() ?: ArrayList<RealPoint>().also { lines += it }
            if (line.lastOrNull() != p) line += p
            last = p
        }

        override fun moveTo(x: Double, y: Double) {
            lines += ArrayList<RealPoint>()
            add(point(x, y))
        }

        override fun lineTo(x: Double, y: Double) = add(point(x, y))

        override fun curveTo(control: RealPoint, end: RealPoint) =
            QuadraticBezier(last, point(control.x, control.y), point(end.x, end.y)).toPoints(CURVE_ERROR).forEach(::add)

        override fun curveTo(first: RealPoint, second: RealPoint, end: RealPoint) =
            Bezier(last, point(first.x, first.y), point(second.x, second.y), point(end.x, end.y)).toPoints(CURVE_ERROR).forEach(::add)

        fun contours(): List<Contour> {
            for (line in lines) if (line.size > 1 && line.first() == line.last()) line.removeAt(line.lastIndex)
            lines.removeAll { it.size < LEAST_CORNERS }
            val whole = lines.sumOf { areaOf(it) }
            return lines.map { line ->
                val points = if (isThickened) thickened(line, whole > 0) else line
                Contour(
                    DoubleArray(2 * points.size) { if (it % 2 == 0) points[it / 2].x else points[it / 2].y },
                    areaOf(line) * whole <= 0,
                )
            }
        }

        private fun areaOf(line: List<RealPoint>) = line.indices.sumOf { i ->
            val p = line[i]
            val q = line[if (i == line.lastIndex) 0 else i + 1]
            (q.x - p.x) * (q.y + p.y)
        }

        /** Moves each side of [line] out by half of what the strokes get wider, and all of it to the right and up as far. */
        private fun thickened(line: List<RealPoint>, isClockwise: Boolean): List<RealPoint> = line.indices.map { i ->
            val p = line[i]
            val before = direction(line[if (i == 0) line.lastIndex else i - 1], p)
            val after = direction(p, line[if (i == line.lastIndex) 0 else i + 1])
            val side = if (isClockwise) THICKER / 2 else -THICKER / 2
            val straightness = before.x * after.x + before.y * after.y
            val out = if (straightness > SHARPEST) side / (1 + straightness) else 0.0
            RealPoint(p.x + THICKER / 2 - (before.y + after.y) * out, p.y + THICKER / 2 + (before.x + after.x) * out)
        }

        private fun direction(from: RealPoint, to: RealPoint): RealPoint {
            val length = hypot(to.x - from.x, to.y - from.y)
            return if (length == 0.0) RealPoint(0.0, 0.0) else RealPoint((to.x - from.x) / length, (to.y - from.y) / length)
        }
    }

    /** A box in the place of a glyph that the font has no outline for. */
    private fun missing(advance: Double, em: Int): List<Contour> {
        fun box(left: Double, bottom: Double, right: Double, top: Double) =
            doubleArrayOf(left, bottom, right, bottom, right, top, left, top)
        val unscaled = EM.toDouble() / em
        val right = maxOf(abs(advance) * unscaled - EM * 0.02, EM * 0.2)
        val left = EM * 0.03
        val pen = EM * 0.06
        val height = EM * 0.72
        val innerLeft = EM * 0.09
        val innerTop = EM * 0.66
        return listOf(
            Contour(box(left, 0.0, right, height), isHole = false),
            Contour(box(innerLeft, pen, right - pen, innerTop), isHole = true),
        )
    }

    private companion object {
        const val TILT = TILT_DEGREES * PI / 180
        const val THICKER = 4.0
        const val LEAST_CORNERS = 3
        const val SHARPEST = -0.9375
    }
}
