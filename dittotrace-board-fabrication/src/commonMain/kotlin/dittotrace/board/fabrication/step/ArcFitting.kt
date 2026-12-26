package dittotrace.board.fabrication.step

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.add
import dittotrace.geometry.arcCenter
import dittotrace.geometry.arcIndex
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.normalized180
import dittotrace.geometry.removeShape
import dittotrace.geometry.selfCrossingWithArcs
import dittotrace.geometry.slice
import dittotrace.geometry.toReal
import kotlin.math.abs

/** This closed line with arcs again where its corners are on one, so that round walls are smooth. */
internal fun Polyline.withArcs(): Polyline = if (size < LEAST_CORNERS || !isClosed || arcs.isNotEmpty()) this else ArcFitter(this).fitted()

private class ArcFitter(private val line: Polyline) {
    private val out = Polyline()

    /** The last corner that an arc may go to. */
    private var end = line.size - TRIPLE

    fun fitted(): Polyline {
        var first = -TRIPLE
        while (first < line.size - TRIPLE) {
            val last = lastOnCircle(first)?.takeIf { addArc(first, it) }
            if (last == null) {
                if (first < 0) end = first + line.size
                out.add(at(first))
            }
            first = (last ?: first) + 1
        }
        out.isClosed = true
        joinEnds()
        return out
    }

    private fun at(index: Int): Point = line[index.mod(line.size)]

    /** The last corner on the circle through the three from [first] on, where there is any more. */
    private fun lastOnCircle(first: Int): Int? {
        val corners = List(TRIPLE) { at(first + it).toReal() }
        val ways = corners.zipWithNext { a, b -> b - a }
        val (one, two) = ways.map { it.length }
        val bend = turn(ways[0], ways[1])
        if (isUneven(one, two) || bend < LEAST_TURN || bend >= mostTurn(maxOf(one, two))) return null
        val center = arcCenter(corners[0], corners[1], corners[2])
        val radius = (corners[0] - center).length
        var last: Int? = null
        var before = corners[2]
        var way = ways[1]
        for (k in first + TRIPLE..end) {
            val corner = at(k).toReal()
            val next = corner - before
            val isOff = abs(radius - (corner - center).length) > REACH || isUneven(next.length, one)
            if (isOff || turn(way, next) >= mostTurn(maxOf(one, two, next.length))) break
            last = k
            before = corner
            way = next
        }
        return last
    }

    private fun turn(a: RealPoint, b: RealPoint): Double = abs((Angle.of(a) - Angle.of(b)).normalized180().degrees)

    private fun isUneven(a: Double, b: Double) = abs(a - b) > maxOf(a, b) * MOST_UNEVEN

    private fun mostTurn(length: Double) = if (length < SMALL) MOST_SMALL_TURN else MOST_TURN

    /** Adds an arc over the corners from [first] to [last] where it fits them all and crosses nothing. */
    private fun addArc(first: Int, last: Int): Boolean {
        val arc = Arc(at(first), at((first + last) / 2), at(last))
        val isOff = (first + 1 until last).any { k -> at(k).let { (it.toReal() - arc.nearestPoint(it).toReal()).length > REACH } }
        if (isOff || abs(arc.sweep.degrees) < LEAST_SWEEP) return false
        // An arc that goes on past the start takes the place of the corners that are there already.
        val over = last - (line.size - TRIPLE)
        if (over > 0 && !out.isArcSegment(0)) repeat(over) { out.removeShape(0) }
        val trial = out.copy()
        trial.add(arc)
        trial.add(line.slice(last.mod(line.size), maxOf(last.mod(line.size), line.size - TRIPLE)))
        trial.isClosed = true
        if (trial.selfCrossingWithArcs() != null) return false
        out.add(arc)
        return true
    }

    /** Makes one arc of two that meet where the line starts, and a circle of one that nearly is. */
    private fun joinEnds() {
        if (!out.isArcSegment(0) || !out.isArcSegment(out.segmentCount - 1)) return
        val first = out.arcs[out.arcIndex(0)]
        val last = out.arcs[out.arcIndex(out.segmentCount - 1)]
        if (first === last) {
            if ((first.end - first.start).toReal().length >= CIRCLE_GAP) return
            out.clear()
            out.add(Arc.about(first.center, first.start, Angle.FULL))
            out.isClosed = true
            return
        }
        if (abs(first.radius - last.radius) > REACH || (first.center - last.center).toReal().length > REACH) return
        out.removeShape(0)
        out.removeShape(out.lastIndex)
        out.add(Arc(last.start, last.mid, first.end))
    }
}

private const val LEAST_CORNERS = 4
private const val TRIPLE = 3

/** How far corners may be off an arc. */
private const val REACH = 1000.0

/** How much of the longer side two sides may differ by. */
private const val MOST_UNEVEN = 0.8
private const val LEAST_TURN = 0.1
private const val MOST_TURN = 30.0
private const val MOST_SMALL_TURN = 46.0
private const val SMALL = 100_000.0

/** Arcs that turn by less, in degrees, are nearly straight. */
private const val LEAST_SWEEP = 10.0
private const val CIRCLE_GAP = 1_000_000.0
