package dittotrace.pdf

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.arcIndex
import dittotrace.geometry.cos
import dittotrace.geometry.isOnArc
import dittotrace.geometry.sin
import dittotrace.maths.rounded
import dittotrace.syntax.ByteSink
import kotlin.math.abs
import kotlin.math.ceil

/** Lines and curves that are drawn or filled in one go. */
class PdfPath {
    private val steps = ArrayList<Step>()

    /** Where the pen is after the last step. */
    private var at: Point? = null

    private sealed interface Step {
        class Move(val to: Point) : Step

        class Line(val to: Point) : Step

        class Curve(val control: Point, val endControl: Point, val end: Point) : Step

        data object Close : Step
    }

    fun isEmpty(): Boolean = steps.isEmpty()

    /** Adds [line], which goes on from the last one where it begins at the end of that. */
    fun add(line: Segment) {
        goTo(line.a)
        steps += Step.Line(line.b)
        at = line.b
    }

    /** Adds [line] with its arcs, closed where it is. */
    fun add(line: Polyline) {
        if (line.isEmpty()) return
        start(line[0])
        var i = 1
        while (i < line.size) {
            if (!line.isOnArc(i)) {
                steps += Step.Line(line[i++])
                continue
            }
            val number = line.arcIndex(i)
            val arc = line.arcs[number]
            turn(arc.center, arc.radius, Angle.between(arc.center, arc.start), arc.sweep)
            while (i < line.size && line.isOnArc(i) && line.arcIndex(i) == number) i++
        }
        if (line.size == 1) steps += Step.Line(line[0])
        if (line.isClosed) steps += Step.Close
        at = if (line.isClosed) null else line[line.lastIndex]
    }

    fun add(area: PolygonSet) {
        for (polygon in area.polygons) polygon.contours.forEach(::add)
    }

    fun addCircle(center: Point, radius: Double) {
        start(pointAt(center, radius, Angle.ZERO))
        turn(center, radius, Angle.ZERO, Angle.FULL)
        steps += Step.Close
        at = null
    }

    /** Adds the arc from the angle [start] on by [sweep], both growing from x to y. */
    fun addArc(center: Point, radius: Double, start: Angle, sweep: Angle) {
        goTo(pointAt(center, radius, start))
        turn(center, radius, start, sweep)
        at = pointAt(center, radius, start + sweep)
    }

    /** Adds the curve from [start] to [end] with these control points. */
    fun addCurve(start: Point, control: Point, endControl: Point, end: Point) {
        goTo(start)
        steps += Step.Curve(control, endControl, end)
        at = end
    }

    private fun goTo(p: Point) {
        if (p != at) start(p)
    }

    private fun start(p: Point) {
        steps += Step.Move(p)
        at = p
    }

    /** Goes around [center] in curves of a quarter turn at most, which are off by less than a thousandth of the radius. */
    private fun turn(center: Point, radius: Double, start: Angle, sweep: Angle) {
        val count = maxOf(1, ceil(abs(sweep.degrees) / Angle.QUARTER.degrees - ROUNDING).toInt())
        val part = sweep / count.toDouble()
        val quarter = part / 2.0 / 2.0
        val reach = radius * FOUR_THIRDS * quarter.sin() / quarter.cos()
        for (i in 0 until count) {
            val from = start + part * i.toDouble()
            val to = from + part
            steps += Step.Curve(
                offset(pointAt(center, radius, from), from + Angle.QUARTER, reach),
                offset(pointAt(center, radius, to), to - Angle.QUARTER, reach),
                pointAt(center, radius, to),
            )
        }
    }

    private fun pointAt(center: Point, radius: Double, angle: Angle) = offset(center, angle, radius)

    private fun offset(from: Point, angle: Angle, length: Double) =
        Point((from.x + length * angle.cos()).rounded(), (from.y + length * angle.sin()).rounded())

    internal fun write(sink: ByteSink, ticks: Ticks) {
        fun put(p: Point) = sink.ascii("${ticks.x(p)} ${ticks.y(p)} ")
        for (step in steps) {
            when (step) {
                is Step.Move -> {
                    put(step.to)
                    sink.ascii("m\n")
                }
                is Step.Line -> {
                    put(step.to)
                    sink.ascii("l\n")
                }
                is Step.Curve -> {
                    put(step.control)
                    put(step.endControl)
                    put(step.end)
                    sink.ascii("c\n")
                }
                Step.Close -> sink.ascii("h\n")
            }
        }
    }

    private companion object {
        const val FOUR_THIRDS = 4.0 / 3

        /** How much more than a whole number of quarters still counts as that. */
        const val ROUNDING = 1e-9
    }
}

/** The cosine and the sine of this. */
internal fun Angle.direction(): Pair<Double, Double> = cos() to sin()
