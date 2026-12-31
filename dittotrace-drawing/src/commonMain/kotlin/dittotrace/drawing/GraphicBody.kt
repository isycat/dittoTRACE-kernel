package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import kotlin.math.PI
import dittotrace.geometry.Bezier as BezierCurve

/** Whether the figure comes back to where it starts. */
val Figure.isClosed: Boolean get() = when (this) {
    is Figure.Rectangle, is Figure.Circle -> true
    is Figure.Ellipse -> !isArc
    is Figure.Polygon -> line.isClosed
    is Figure.Segment, is Figure.Arc, is Figure.Bezier -> false
}

/** Where an open figure starts and ends, or null for one that has no ends. */
val Figure.ends: Segment? get() = when (this) {
    is Figure.Segment -> Segment(start, end)
    is Figure.Arc -> Segment(start, end)
    is Figure.Bezier -> Segment(start, end)
    is Figure.Ellipse -> if (isArc) curve().let { Segment(it.start, it.end) } else null
    is Figure.Polygon -> if (line.isClosed || line.size < 2) null else Segment(line.first(), line.last())
    is Figure.Rectangle, is Figure.Circle -> null
}

internal fun Figure.Bezier.curve(): BezierCurve = BezierCurve(start, startControl, endControl, end)

internal fun Figure.Arc.shape(width: Int): Arc = Arc.about(center, start, sweep, width)

/** The figure as one line of points that stays within [error] of it. */
fun Figure.toPolyline(error: Int): Polyline = when (this) {
    is Figure.Segment -> Polyline(PointList.of(listOf(start, end)))
    is Figure.Rectangle -> outline(error)
    is Figure.Circle -> Arc.about(center, edge, Angle.FULL).toPolyline(error).apply { isClosed = true }
    is Figure.Arc -> shape(0).toPolyline(error)
    is Figure.Bezier -> Polyline(curve().toPoints(error))
    is Figure.Ellipse -> curve().toPolyline(error)
    is Figure.Polygon -> line
}

/** The area the figure closes off: a wedge for an arc, and what the chord closes for another open curve. Null where there is none. */
fun Figure.area(error: Int): Polyline? {
    if (this is Figure.Segment) return null
    val line = toPolyline(error).let { if (it.isClosed) it else it.copy() }
    if (this is Figure.Arc) line.add(center)
    line.isClosed = true
    return if (line.size < CORNERS_OF_AREA) null else line
}

/** The box of the figure without the width of its line. One that [isFilled] includes the centre of an arc. */
fun Figure.box(isFilled: Boolean = false): Box = when (this) {
    is Figure.Segment -> Box.ofCorners(start, end)
    is Figure.Rectangle -> box
    is Figure.Circle -> Disc(center, radius).box
    is Figure.Arc -> {
        val ends = Box.ofCorners(start, end).let { if (isFilled) it.merged(center) else it }
        val turn = sweep
        listOf(Point(radius, 0), Point(0, radius), Point(-radius, 0), Point(0, -radius)).foldIndexed(ends) { quarter, box, reach ->
            val offset = (Angle.QUARTER * quarter.toDouble() - startAngle).normalized()
            if (offset > Angle.ZERO && offset < turn) box.merged(center + reach) else box
        }
    }
    is Figure.Bezier -> curve().box
    is Figure.Ellipse -> curve().box
    is Figure.Polygon -> line.points.box
}

/**
 * The lines a graphic is drawn along, each in one piece so that dashes run on. Where an ending covers the end of the line, the
 * line stops short of it; where endings leave nothing of it, there is none.
 */
fun Graphic.lines(error: Int): List<Shape> {
    val before = startEnding.shortening(stroke.width)
    val after = endEnding.shortening(stroke.width)
    val isWhole = figure.isClosed || before + after <= 0
    return when (figure) {
        is Figure.Segment ->
            if (isWhole) {
                listOf(
                    ThickSegment(figure.start, figure.end, stroke.width),
                )
            } else {
                trimmed(figure.toPolyline(error), before, after)
            }
        is Figure.Arc -> if (isWhole) listOf(figure.shape(stroke.width)) else listOfNotNull(figure.trimmed(before, after, stroke.width))
        is Figure.Circle -> listOf(Arc.about(figure.center, figure.edge, Angle.FULL, stroke.width))
        is Figure.Bezier -> listOfNotNull(figure.curve().trimmed(before, after)?.let { Polyline(it.toPoints(error)) })
        is Figure.Ellipse -> if (isWhole) listOf(figure.curve()) else trimmed(figure.toPolyline(error), before, after)
        is Figure.Rectangle, is Figure.Polygon -> figure.toPolyline(error).let { if (isWhole) listOf(it) else trimmed(it, before, after) }
    }
}

private fun trimmed(line: Polyline, before: Int, after: Int): List<Shape> =
    listOfNotNull(line.points.trimmed(before, after)?.let(::Polyline))

/** The line without [before] at its start and [after] at its end, or null where that is all of it. */
internal fun PointList.trimmed(before: Int, after: Int): PointList? {
    val lengths = DoubleArray(size - 1) { (this[it + 1] - this[it]).toReal().length }
    val from = before.toDouble()
    val to = lengths.sum() - after
    if (from >= to) return null
    val result = PointList(size)
    var passed = 0.0
    for (i in lengths.indices) {
        val next = passed + lengths[i]
        fun at(distance: Double): Point = when (distance) {
            passed -> this[i]
            next -> this[i + 1]
            else -> this[i] + ((this[i + 1] - this[i]).toReal() * ((distance - passed) / lengths[i])).rounded()
        }
        if (next > from && passed < to) {
            if (result.isEmpty()) result.add(at(maxOf(from, passed)))
            result.add(at(minOf(to, next)))
        }
        passed = next
    }
    return result
}

/** The arc without [before] at its start and [after] at its end, or null where that is all of it. */
internal fun Figure.Arc.trimmed(before: Int, after: Int, width: Int): Arc? {
    val perUnit = STRAIGHT_ANGLE / (PI * radius)
    val rest = sweep - Angle(perUnit * (before + after))
    return if (rest <= Angle.ZERO) null else Arc.about(center, start.rotated(center, -Angle(perUnit * before)), rest, width)
}

/** The curve without [before] at its start and [after] at its end, or null where that is all of it. */
internal fun BezierCurve.trimmed(before: Int, after: Int): BezierCurve? {
    if (before <= 0 && after <= 0) return this
    val total = length()
    return if (before + after >= total) null else part(parameterAt(before.toDouble(), total), parameterAt(total - after, total))
}

/** The ways the figure goes on past its start and past its end, for endings of these kinds. */
internal fun Figure.outwardAngles(start: LineEnding, end: LineEnding, lineWidth: Int): Pair<Angle, Angle> = when (this) {
    is Figure.Segment -> Angle.between(this.end, this.start) to Angle.between(this.start, this.end)
    is Figure.Arc -> (startAngle - Angle.QUARTER) to (startAngle + sweep + Angle.QUARTER)
    is Figure.Ellipse -> curve().run { (directionAt(startAngle) + Angle.HALF) to directionAt(endAngle) }
    is Figure.Bezier -> curve().run {
        val total = length()
        val back = parameterAt(start.aimLength(lineWidth).toDouble(), total)
        val ahead = parameterAt(total - end.aimLength(lineWidth), total)
        outwardAngle(this@outwardAngles.start, listOf(at(back), firstControl, secondControl, this.end).map { it.rounded() }) to
            outwardAngle(this@outwardAngles.end, listOf(at(ahead), secondControl, firstControl, this.start).map { it.rounded() })
    }
    is Figure.Polygon -> line.points.let { outwardAngle(it[0], listOf(it[1])) to outwardAngle(it.last(), listOf(it[it.size - 2])) }
    is Figure.Rectangle, is Figure.Circle -> Angle.ZERO to Angle.ZERO
}

/** The way from the first of [inside] that is another point to [at]. */
private fun outwardAngle(at: Point, inside: List<Point>): Angle =
    inside.firstOrNull { it != at }?.let { Angle.between(it, at) } ?: Angle.ZERO

private const val CORNERS_OF_AREA = 3
private const val STRAIGHT_ANGLE = 180.0
