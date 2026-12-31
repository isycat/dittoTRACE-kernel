package dittotrace.board.fabrication.step

import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.arcIndex
import dittotrace.geometry.isArcSegment
import dittotrace.step.Bore
import dittotrace.step.Contour
import dittotrace.step.Rim
import dittotrace.step.Slab
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

/** Turns places on a board into places in space: in millimetres from [origin], with y going up. */
internal class Space(private val origin: Point) {
    fun at(p: Point): RealPoint = RealPoint((p.x.toLong() - origin.x) / NANOMETRES, (origin.y.toLong() - p.y) / NANOMETRES)

    /** What is within [polygon] from [bottom] to [top]. A round hole in it becomes a bore. */
    fun slab(polygon: Polygon, bottom: Double, top: Double, more: Openings = Openings(), isFront: Boolean = true): Slab {
        val holes = polygon.holes.map { rim(it.withArcs(), isOutline = false) }
        val round = holes.filterIsInstance<Rim.Circle>().map { Bore(it.center, it.radius, top, bottom) }
        val others = holes.filterIsInstance<Rim.Line>().map { it.contour }
        return Slab(rim(polygon.outline.withArcs(), isOutline = true), bottom, top, others + more.slots, round + more.bores, isFront)
    }

    /** What is around an area, or a hole in one. */
    private fun rim(line: Polyline, isOutline: Boolean): Rim {
        val corners = corners(line)
        val only = corners.singleOrNull() ?: return Rim.Line(turned(corners, isOutline))
        val center = checkNotNull(only.about)
        return Rim.Circle(center, distance(only.at, center))
    }

    /** The corners of [line], those that are nearly in one place as one, and the many of an arc as that at its start. */
    private fun corners(line: Polyline): List<Contour.Corner> {
        val corners = ArrayList<Contour.Corner>()
        fun drop(at: RealPoint) {
            if (corners.lastOrNull()?.let { it.about == null && distance(it.at, at) <= SAME } == true) corners.removeLast()
        }
        var i = 0
        while (i < line.size) {
            val at = at(line[i])
            drop(at)
            if (!line.isArcSegment(i)) {
                corners += Contour.Corner(at)
                i++
                continue
            }
            val next = arcEnd(line, i)
            val center = at(line.arcs[line.arcIndex(i)].center)
            val turnsLeft = turn(at, at(line[(i + 1) % line.size]), center) > 0
            corners += Contour.Corner(at, middle(at, at(line[next % line.size]), center), turnsLeft)
            i = next
        }
        if (corners.size > 1) drop(corners[0].at)
        return corners
    }

    private fun arcEnd(line: Polyline, start: Int): Int {
        val arc = line.arcIndex(start)
        var end = start
        while (end < line.size && line.isArcSegment(end) && line.arcIndex(end) == arc) end++
        return end
    }

    /** The place closest to [center] that is as far from [start] as from [end]. */
    private fun middle(start: RealPoint, end: RealPoint, center: RealPoint): RealPoint {
        val length = distance(start, end)
        if (length == 0.0) return center
        val half = RealPoint((start.x + end.x) / 2, (start.y + end.y) / 2)
        val across = RealPoint((start.y - end.y) / length, (end.x - start.x) / length)
        val way = (center.x - half.x) * across.x + (center.y - half.y) * across.y
        return RealPoint(half.x + across.x * way, half.y + across.y * way)
    }

    /** The slot that [way] is the middle of, as a hole. */
    fun slot(way: ThickSegment): Contour {
        val from = at(way.segment.a)
        val to = at(way.segment.b)
        val length = distance(from, to)
        val radius = way.width / 2 / NANOMETRES
        val side = RealPoint((from.y - to.y) / length * radius, (to.x - from.x) / length * radius)
        fun beside(p: RealPoint, sign: Int) = RealPoint(p.x + side.x * sign, p.y + side.y * sign)
        return Contour(
            listOf(
                Contour.Corner(beside(from, 1)),
                Contour.Corner(beside(to, 1), to, turnsLeft = false),
                Contour.Corner(beside(to, -1)),
                Contour.Corner(beside(from, -1), from, turnsLeft = false),
            ),
        )
    }

    /** The wall of a plated hole along [way], which is [thickness] nanometres thick and goes from [bottom] to [top]. */
    fun tube(way: ThickSegment, thickness: Int, bottom: Double, top: Double): Slab {
        val inner = way.copy(width = way.width - 2 * thickness).takeIf { it.width > 0 }
        if (!way.segment.isPoint) {
            val rim = Rim.Line(turned(slot(way).corners, isOutline = true))
            return Slab(rim, bottom, top, listOfNotNull(inner?.let { slot(it) }))
        }
        val center = at(way.segment.a)
        val bore = inner?.let { Bore(center, it.width / 2 / NANOMETRES, top, bottom) }
        return Slab(Rim.Circle(center, way.width / 2 / NANOMETRES), bottom, top, bores = listOfNotNull(bore))
    }

    companion object {
        const val NANOMETRES: Double = 1e6

        /** Corners that are closer, in millimetres, are one. */
        private const val SAME = 1e-3

        private fun distance(a: RealPoint, b: RealPoint) = hypot(a.x - b.x, a.y - b.y)

        /** How far one turns about [center] on the short way from [a] to [b], above zero against the clock. */
        private fun turn(a: RealPoint, b: RealPoint, center: RealPoint): Double {
            val from = RealPoint(a.x - center.x, a.y - center.y)
            val to = RealPoint(b.x - center.x, b.y - center.y)
            return atan2(from.x * to.y - from.y * to.x, from.x * to.x + from.y * to.y)
        }

        /** The contour against the clock for an outline, and with it for a hole. */
        private fun turned(corners: List<Contour.Corner>, isOutline: Boolean): Contour {
            if (sign(area(corners)) == (if (isOutline) 1.0 else -1.0)) return Contour(corners)
            val last = corners.lastIndex
            return Contour(
                corners.indices.map { k ->
                    val before = corners[(2 * last - k) % corners.size]
                    Contour.Corner(corners[last - k].at, before.about, !before.turnsLeft)
                },
            )
        }

        /** The area against the clock, with the pieces between arcs and their chords as triangles. */
        private fun area(corners: List<Contour.Corner>): Double = corners.indices.sumOf { i ->
            val a = corners[i]
            val b = corners[(i + 1) % corners.size].at
            val beyond = if (a.about == null) 0.0 else bulge(a, b)
            a.at.x * b.y - b.x * a.at.y + beyond
        }

        /** Twice the area between the arc from [from] and its chord, below zero where it turns right. */
        private fun bulge(from: Contour.Corner, to: RealPoint): Double {
            val about = checkNotNull(from.about)
            val turn = turn(from.at, to, about)
            val sweep = if (from.turnsLeft) turn.mod(2 * PI) else -(-turn).mod(2 * PI)
            val radius = distance(from.at, about)
            return radius * radius * (sweep - sin(turn))
        }
    }
}

/** Holes in a body: [slots] that go all through it, and round ones. */
internal class Openings(val slots: List<Contour> = emptyList(), val bores: List<Bore> = emptyList())
