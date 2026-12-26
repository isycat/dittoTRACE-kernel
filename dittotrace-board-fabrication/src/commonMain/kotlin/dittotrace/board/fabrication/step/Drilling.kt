package dittotrace.board.fabrication.step

import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.addOval
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.subtract
import dittotrace.step.Bore
import dittotrace.step.Slab

/** Makes the body of a board out of its outline. */
internal class Drilling(private val space: Space, private val heights: BoardHeights) {
    private val plain = ArrayList<DrilledHole>()

    /** Holes that are widened from one side but were made without that. */
    val simplified: List<DrilledHole> get() = plain

    /** What [holes] leave of [area]. Holes that touch its edges or each other become a part of its outline. */
    fun body(area: PolygonSet, holes: List<DrilledHole>): List<Slab> {
        val range = heights.body
        val inside = holes.filter { hole -> hole.isSlot || hole.walls(range.endInclusive, range.start).isNotEmpty() }
        val touching = touching(area, inside)
        inside.filterIndexedTo(plain) { i, hole -> hole.isWidened && (hole.isSlot || touching[i]) }
        val pieces = area.copy()
        val cut = inside.filterIndexed { i, hole -> touching[i] && (hole.isSlot || hole.cuts.first().reaches(range)) }
        if (cut.isNotEmpty()) {
            pieces.forgetArcs()
            val gaps = PolygonSet()
            for (hole in cut) gaps.addOval(hole.way.segment.a, hole.way.segment.b, hole.way.width, CURVE_ERROR, ErrorSide.INSIDE)
            pieces.subtract(gaps)
        }
        val loose = inside.filterIndexed { i, _ -> !touching[i] }.groupBy { hole ->
            pieces.polygons.indexOfFirst { it.contains(hole.way.segment.a) }
        }
        return pieces.polygons.mapIndexed { i, polygon ->
            space.slab(polygon, range.start, range.endInclusive, openings(loose[i].orEmpty()))
        }
    }

    private fun Cut.reaches(range: ClosedFloatingPointRange<Double>) = top >= range.endInclusive && bottom <= range.start

    private fun openings(holes: List<DrilledHole>): Openings {
        val (slots, round) = holes.partition { it.isSlot }
        val bores = round.flatMap { hole ->
            hole.walls(heights.body.endInclusive, heights.body.start).map { Bore(space.at(hole.way.segment.a), it) }
        }
        return Openings(slots.map { space.slot(it.way) }, bores)
    }

    /** Which of [holes] come too close to an edge of [area] or to another hole to be a hole of their own. */
    private fun touching(area: PolygonSet, holes: List<DrilledHole>): BooleanArray {
        val touching = BooleanArray(holes.size)
        val reach = IntArray(holes.size) { holes[it].let { hole -> (hole.widest * Space.NANOMETRES).toInt() + LEAST_WALL } }
        val boxes = holes.indices.map { Box.ofCorners(holes[it].way.segment.a, holes[it].way.segment.b).inflated(reach[it]) }
        for (i in holes.indices) {
            touching[i] = area.polygons.any { polygon ->
                polygon.contours.any { it.box.intersects(boxes[i]) && it.isWithin(reach[i], holes[i]) }
            }
        }
        val order = holes.indices.sortedBy { boxes[it].left }
        for ((n, i) in order.withIndex()) {
            for (m in n + 1 until order.size) {
                val k = order[m]
                if (boxes[k].left > boxes[i].right) break
                val least = reach[i].toLong() + reach[k]
                if (boxes[k].intersects(boxes[i]) && holes[i].way.segment.squaredDistanceTo(holes[k].way.segment) < least * least) {
                    touching[i] = true
                    touching[k] = true
                }
            }
        }
        return touching
    }

    private val DrilledHole.widest: Double get() = cuts.maxOf { maxOf(it.topRadius, it.bottomRadius) }

    private fun Polyline.isWithin(reach: Int, hole: DrilledHole): Boolean {
        val squared = reach.toLong() * reach
        forEachSegment { if (it.squaredDistanceTo(hole.way.segment) < squared) return true }
        return false
    }

    private companion object {
        /** Walls that are thinner, by twice this in nanometres, are none. */
        const val LEAST_WALL = 5_000
        const val CURVE_ERROR = 500
    }
}
