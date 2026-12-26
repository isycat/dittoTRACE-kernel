package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Ellipse
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.arcIndex
import dittotrace.geometry.cos
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.minOf
import dittotrace.geometry.normalized
import dittotrace.geometry.rounded
import dittotrace.geometry.sin
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.sqrt

/** How long dashes and the gaps between them look, by the width of the line. */
data class DashLengths(val dash: Double = 12.0, val gap: Double = 3.0)

/** Whether a line of this style is not broken. */
val LineStyle.isSolid: Boolean get() = this <= LineStyle.SOLID

/** The strokes that the line of the graphic is drawn with where its style breaks it. It is off by [error] at most. */
fun Graphic.dashes(lengths: DashLengths, error: Int): List<Segment> {
    val pen = DashPen(stroke.style, stroke.width, lengths)
    // Only along a curve do dashes run on past the ends of its pieces.
    val runsOn = figure is Figure.Bezier
    lines(error).forEach { if (it is Polyline && !runsOn) pen.drawSides(it, figure is Figure.Rectangle) else pen.draw(it) }
    return pen.strokes
}

/** The strokes of a [line] of this kind. */
fun Stroke.dashes(line: Segment, lengths: DashLengths): List<Segment> = DashPen(style, width, lengths).also { it.draw(line) }.strokes

private class DashPen(private val style: LineStyle, width: Int, lengths: DashLengths) {
    val strokes = ArrayList<Segment>()

    /** Dashes at even places and gaps at odd ones. Round ends make each dash longer by the width of the line. */
    private val pattern: DoubleArray = run {
        val dash = maxOf(lengths.dash - 1.0, 1.0) * width
        val gap = maxOf(lengths.gap + 1.0, 1.0) * width
        val dot = DOT_LENGTH * width
        when (style) {
            LineStyle.DEFAULT, LineStyle.SOLID -> error("a solid line has no dashes")
            LineStyle.DASH -> doubleArrayOf(dash, gap)
            LineStyle.DOT -> doubleArrayOf(dot, gap)
            LineStyle.DASH_DOT -> doubleArrayOf(dash, gap, dot, gap)
            LineStyle.DASH_DOT_DOT -> doubleArrayOf(dash, gap, dot, gap, dot, gap)
        }
    }

    fun draw(line: Shape) = when (line) {
        is ThickSegment -> draw(line.segment)
        is Arc -> draw(line)
        is Ellipse -> draw(line)
        is Polyline -> drawOn(line)
        else -> error("not a line: $line")
    }

    /** Draws each side on its own, and the arcs of a rectangle as arcs. */
    fun drawSides(line: Polyline, keepsArcs: Boolean) {
        val drawn = HashSet<Int>()
        for (i in 0 until line.segmentCount) {
            if (keepsArcs && line.isArcSegment(i)) {
                val number = line.arcIndex(i)
                if (drawn.add(number)) draw(line.arcs[number])
            } else {
                draw(line.segment(i))
            }
        }
    }

    fun draw(line: Segment) {
        val box = Box.ofCorners(line.a, line.b)
        val direction = atan2(line.b.y.toDouble() - line.a.y, line.b.x.toDouble() - line.a.x)
        val step = RealPoint(cos(direction), sin(direction))
        var start = line.a.toReal()
        for (i in 0 until MOST_STROKES) {
            val next = start + step * pattern[i % pattern.size]
            val stroke = box.clipped(start.rounded(), next.rounded()) ?: break
            if (i % 2 == 0) strokes += stroke
            start = next
        }
    }

    /** Dashes run on past the corners of the [line]. */
    private fun drawOn(line: Polyline) {
        if (pattern.sum() <= 0.0) return
        var element = 0
        var left = pattern[0]
        for (i in 0 until line.segmentCount) {
            val side = line.segment(i)
            val way = side.b.toReal() - side.a.toReal()
            val length = way.length
            if (length == 0.0) continue
            val step = way / length
            var start = side.a.toReal()
            var walked = 0.0
            while (walked < length) {
                val part = minOf(left, length - walked)
                val next = start + step * part
                if (element % 2 == 0) strokes += Segment(start.rounded(), next.rounded())
                walked += part
                left -= part
                start = next
                if (left <= 0.0) left = pattern[++element % pattern.size]
            }
        }
    }

    private fun draw(arc: Arc) {
        val circumference = 2.0 * PI * arc.radius
        var (start, last) = turn(Angle.between(arc.center, arc.start), Angle.between(arc.center, arc.end))
        fun at(angle: Angle) =
            Point(arc.center.x + (arc.radius * angle.cos()).rounded(), arc.center.y + (arc.radius * angle.sin()).rounded())
        var i = 0
        while (i < MOST_STROKES && start < last) {
            val end = minOf(start + Angle.FULL * pattern[i % pattern.size] / circumference, last)
            when {
                i % 2 != 0 -> Unit
                style != LineStyle.DOT && i % pattern.size == 0 -> bend(start, end, ::at)
                else -> strokes += Segment(at(start), at(end))
            }
            start = end
            i++
        }
    }

    /** Goes from [start] to [end] in steps so small that they look bent. */
    private inline fun bend(start: Angle, end: Angle, at: (Angle) -> Point) {
        var angle = start
        while (angle < end) {
            strokes += Segment(at(angle), at(minOf(angle + BEND_STEP, end)))
            angle += BEND_STEP
        }
    }

    /** Lengths are measured along the curve, so that dashes are as long where it bends more. */
    private fun draw(ellipse: Ellipse) {
        val (start, end) = turn(ellipse.startAngle, ellipse.endAngle)
        val curve = CurveLengths(ellipse, start.radians, end.radians)
        var walked = 0.0
        var i = 0
        while (i < MOST_STROKES && walked < curve.whole) {
            val next = minOf(walked + pattern[i % pattern.size], curve.whole)
            if (i % 2 == 0) bend(curve.angleAt(walked), curve.angleAt(next), ellipse::pointAt)
            walked = next
            i++
        }
    }

    /** The angles from [start] to [end] such that the second is the larger one. */
    private fun turn(start: Angle, end: Angle): Pair<Angle, Angle> = when {
        end == start -> start to start + Angle.FULL
        start < end -> start to end
        end < Angle.ZERO -> start to end.normalized()
        else -> start.normalized() - Angle.FULL to end
    }

    private companion object {
        /** Shorter lines are not seen. */
        const val DOT_LENGTH = 0.2
        const val MOST_STROKES = 10_000
        val BEND_STEP = Angle(0.5)
    }
}

/** How long an [ellipse] is from the angle [from] on. */
private class CurveLengths(ellipse: Ellipse, private val from: Double, private val to: Double) {
    private val center = ellipse.center
    private val major = ellipse.majorRadius.toDouble()
    private val minor = ellipse.minorRadius.toDouble()
    private val sine = ellipse.rotation.sin()
    private val cosine = ellipse.rotation.cos()

    private val lengths = DoubleArray(PARTS + 1).also { lengths ->
        var before = at(from)
        for (i in 1..PARTS) {
            val here = at(from + (to - from) * i / PARTS)
            val x = here.x - before.x
            val y = here.y - before.y
            lengths[i] = lengths[i - 1] + sqrt(x * x + y * y)
            before = here
        }
    }

    val whole: Double get() = lengths[PARTS]

    private fun at(angle: Double): RealPoint {
        val x = major * cos(angle)
        val y = minor * sin(angle)
        return RealPoint(center.x + x * cosine - y * sine, center.y + x * sine + y * cosine)
    }

    fun angleAt(length: Double): Angle {
        val radians = when {
            length >= whole -> to
            length <= 0.0 -> from
            else -> {
                val i = lengths.indexOfFirst { it > length } - 1
                val part = lengths[i + 1] - lengths[i]
                val share = if (part > 0.0) (length - lengths[i]) / part else 0.0
                val first = from + (to - from) * i / PARTS
                val second = from + (to - from) * (i + 1) / PARTS
                first + share * (second - first)
            }
        }
        return Angle.ofRadians(radians)
    }

    private companion object {
        const val PARTS = 1024
    }
}

/** What of the segment from [from] to [to] is in this box, or null where none of it is. */
private fun Box.clipped(from: Point, to: Point): Segment? {
    var a = from
    var b = to
    while (a !in this || b !in this) {
        if (isBeside(a, b)) return null
        val edge = crossing(if (a in this) b else a, a, b)
        if (a in this) b = edge else a = edge
    }
    return Segment(a, b)
}

/** Whether both points are past the same side. */
private fun Box.isBeside(a: Point, b: Point) =
    maxOf(a.x, b.x) < left || minOf(a.x, b.x) > right || maxOf(a.y, b.y) < top || minOf(a.y, b.y) > bottom

/** Where the line from [a] to [b] crosses a side of the box that [p] is past. */
private fun Box.crossing(p: Point, a: Point, b: Point): Point {
    fun x(y: Int) = Point((a.x + (b.x - a.x) * (y - a.y).toLong() / (b.y - a.y)).toInt(), y)
    fun y(x: Int) = Point(x, (a.y + (b.y - a.y) * (x - a.x).toLong() / (b.x - a.x)).toInt())
    return when {
        p.y > bottom -> x(bottom)
        p.y < top -> x(top)
        p.x > right -> y(right)
        else -> y(left)
    }
}
