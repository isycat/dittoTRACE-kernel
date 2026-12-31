package dittotrace.board.view

import dittotrace.board.BoardTextBox
import dittotrace.drawing.Figure
import dittotrace.drawing.FontSource
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.RunStyle
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.box
import dittotrace.drawing.wrapped
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.addOval
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.subtract
import dittotrace.geometry.toList
import dittotrace.maths.rounded
import kotlin.math.abs

/** A text in the frame of [source], its lines broken to fit. The angle of the text turns the frame about its middle. */
class TextBoxForm(val source: BoardTextBox, text: String, fonts: FontSource) : Form {
    private val angle = source.content.format.angle.normalized()

    /** The corners of the frame, from the one where the text starts on. */
    val corners: List<Point> = corners(source.outline, angle)

    private val border = maxOf(0, source.border.width)

    /** The text, broken into lines. */
    val text: TextForm = run {
        val format = source.content.format
        val margins = source.margins
        val room = if (format.angle.isHorizontal) margins.left + margins.right else margins.top + margins.bottom
        val width = (corners[1] - corners[0]).length - room
        val lines = format.font(fonts).wrapped(text, width, format.size, format.penWidth(), RunStyle(format.isItalic, format.isBold))
        TextForm(lines, textPlace(), format.copy(angle = angle), fonts, source.drawn)
    }

    override val box: Box = corners.fold(Box.EMPTY) { box, p -> box.merged(p) }.inflated(border / 2)

    override val missingFonts: Set<String> get() = text.missingFonts

    /** The frame, whose inside is not part of it. */
    val frame: List<Shape> get() = if (!source.hasBorder && border == 0) emptyList() else sides().map { ThickSegment(it, border) }

    override val shape: Shape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        CompoundShape(this.text.glyphs.parts + if (source.border.width >= 0) sides().map { ThickSegment(it, border) } else emptyList())
    }

    private val line: Polyline get() = (source.outline as? Figure.Polygon)?.line ?: Polyline(corners, closed = true)

    private fun sides(): List<Segment> = line.let { line -> (0 until line.segmentCount).map(line::segment) }

    /** The inside of the frame, and the frame where it has a border. */
    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        target.addOutline(line.copy())
        val width = source.border.width + 2 * clearance
        if (source.hasBorder && width > 0) sides().forEach { target.addOval(it.a, it.b, width, error, side) }
    }

    /** What is drawn: the text without its frame, or the field it is cut out of. */
    fun addTextTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        if (!source.isKnockout) return text.addTo(target, clearance, error, side)
        val field = PolygonSet().also { addTo(it, clearance, error, side) }
        field.subtract(text.glyphArea(error, side))
        target.add(field)
    }

    /** The least size, along the board's axes, in which the text has room as high as it is. */
    val leastSize: Point get() {
        if (source.content.text.isEmpty()) return Point.ZERO
        val margins = source.margins
        val height = abs(text.lineBox.height).toInt() +
            if (source.content.format.angle.isHorizontal) margins.top + margins.bottom else margins.left + margins.right
        return if (angle.isVertical) Point(height, 0) else Point(0, height)
    }

    private fun textPlace(): Point {
        val format = source.content.format
        val (a, b, c, d) = corners
        val horizontal = if (!format.isMirrored) {
            format.horizontal
        } else {
            when (format.horizontal) {
                HorizontalAlign.LEFT -> HorizontalAlign.RIGHT
                HorizontalAlign.CENTER -> HorizontalAlign.CENTER
                HorizontalAlign.RIGHT -> HorizontalAlign.LEFT
            }
        }
        val (left, right) = when (format.vertical) {
            VerticalAlign.TOP -> a to b
            VerticalAlign.CENTER -> (a + d) / 2 to (b + c) / 2
            VerticalAlign.BOTTOM -> d to c
        }
        val anchor = when (horizontal) {
            HorizontalAlign.LEFT -> left
            HorizontalAlign.CENTER -> if (format.vertical == VerticalAlign.CENTER) middle(corners) else (left + right) / 2
            HorizontalAlign.RIGHT -> right
        }
        val margins = source.margins
        val x = when (horizontal) {
            HorizontalAlign.LEFT -> margins.left
            HorizontalAlign.CENTER -> 0
            HorizontalAlign.RIGHT -> -margins.right
        }
        val y = when (format.vertical) {
            VerticalAlign.TOP -> margins.top
            VerticalAlign.CENTER -> 0
            VerticalAlign.BOTTOM -> -margins.bottom
        }
        return anchor + Point(x, y).rotated(angle)
    }

    private companion object {
        /** The sum of four corners can be more than fits a coordinate. */
        fun middle(corners: List<Point>) = Point(
            (corners.sumOf { it.x.toLong() } / corners.size.toDouble()).rounded(),
            (corners.sumOf { it.y.toLong() } / corners.size.toDouble()).rounded(),
        )

        fun corners(outline: Figure, angle: Angle): List<Point> {
            if (outline is Figure.Rectangle) {
                val box = Box.ofCorners(outline.start, outline.end)
                val center = Point(((box.left.toLong() + box.right) / 2).toInt(), ((box.top.toLong() + box.bottom) / 2).toInt())
                return cornersOf(box).map { if (angle.isZero) it else it.rotated(center, angle) }
            }
            val quarters = (angle.degrees / RIGHT_ANGLE).toInt()
            val upright = if (angle.isCardinal) cornersOf(outline.box()) else extremes(outline)
            return List(upright.size) { upright[(it + upright.size - quarters) % upright.size] }
        }

        private fun cornersOf(box: Box) =
            listOf(Point(box.left, box.top), Point(box.right, box.top), Point(box.right, box.bottom), Point(box.left, box.bottom))

        /** The points furthest to the left, up, to the right and down. */
        private fun extremes(outline: Figure): List<Point> {
            val points = (outline as? Figure.Polygon)?.line?.points?.toList().orEmpty().ifEmpty { listOf(Point.ZERO) }
            return listOf(points.minBy { it.x }, points.minBy { it.y }, points.maxBy { it.x }, points.maxBy { it.y })
        }

        const val RIGHT_ANGLE = 90.0
    }
}
