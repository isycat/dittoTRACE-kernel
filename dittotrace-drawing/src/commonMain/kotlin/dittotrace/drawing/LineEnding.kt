package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * What an open line ends in. [length] is along the line and [width] across it: one of 0 is as the other, and both of 0
 * follow from the width of the line.
 */
data class LineEnding(val style: Style = Style.NONE, val length: Int = 0, val width: Int = 0, val stroke: Stroke = Stroke()) {
    enum class Style { NONE, ARROW, CIRCLE, SQUARE, ARROW_OPEN }

    /** The length and the width it is drawn with, at the end of a line [lineWidth] wide. */
    fun size(lineWidth: Int): Point {
        val automatic = (lineWidth * SIZE_FACTOR).rounded()
        return Point(
            if (length > 0) {
                length
            } else if (width > 0) {
                width
            } else {
                automatic
            },
            if (width > 0) {
                width
            } else if (length > 0) {
                length
            } else {
                automatic
            },
        )
    }

    /** How much shorter the line is drawn, so that it does not show past this. */
    fun shortening(lineWidth: Int): Int {
        val along = size(lineWidth).x
        val covered = when (style) {
            Style.NONE, Style.ARROW_OPEN -> return 0
            Style.ARROW -> along
            Style.CIRCLE, Style.SQUARE -> along / 2
        }
        return if (stroke.width > 0) maxOf(0, covered - stroke.width / 2) else covered
    }

    /** How far back from its end a curve gives the direction this is drawn in. */
    fun aimLength(lineWidth: Int): Int = if (style == Style.ARROW_OPEN) size(lineWidth).x else shortening(lineWidth)

    /** The outline of this at the end [at] of a line that goes in the direction of [tangent] there. */
    fun outline(at: Point, tangent: Angle, lineWidth: Int): PointList {
        val size = size(lineWidth)
        val halfLength = size.x / 2
        val halfWidth = size.y / 2
        val points = when (style) {
            Style.NONE -> emptyList()
            Style.ARROW -> listOf(Point.ZERO, Point(-size.x, halfWidth), Point(-size.x, -halfWidth), Point.ZERO)
            Style.ARROW_OPEN -> listOf(Point(-size.x, -halfWidth), Point.ZERO, Point(-size.x, halfWidth))
            Style.CIRCLE -> List(CIRCLE_SIDES + 1) { side ->
                val angle = 2.0 * PI * side / CIRCLE_SIDES
                Point((halfLength * cos(angle)).rounded(), (halfWidth * sin(angle)).rounded())
            }
            Style.SQUARE -> listOf(
                Point(halfLength, halfWidth),
                Point(halfLength, -halfWidth),
                Point(-halfLength, -halfWidth),
                Point(-halfLength, halfWidth),
                Point(halfLength, halfWidth),
            )
        }
        return PointList(points.size).also { list -> points.forEach { list.add(it.rotated(Point.ZERO, -tangent) + at) } }
    }

    companion object {
        val NONE: LineEnding = LineEnding()

        private const val SIZE_FACTOR = 5.0
        private const val CIRCLE_SIDES = 32
    }
}
