package dittotrace.board.zones

import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.geometry.deflate
import dittotrace.geometry.inflate
import dittotrace.geometry.intersect
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract

/**
 * Tells which spokes end on copper that is left of [fill] outside [holes] and [others] where all that is narrower than twice
 * [half] is taken away. To work that out for the whole fill takes long, so it is only done around the few ends that are near an edge.
 */
internal class SpokeEnds(
    private val fill: PolygonSet,
    private val holes: PolygonSet,
    private val others: PolygonSet,
    private val half: Int,
    private val error: Int,
) {
    private val fillIndex = RowIndex(fill)
    private val cutIndexes = listOf(holes, others).filter { it.isNotEmpty() }.map(::RowIndex)

    fun areOnCopper(ends: List<Point>): BooleanArray {
        val known = ends.map(::isOnCopper)
        val open = known.indices.filter { known[it] == null }
        val near = if (open.isEmpty()) null else RowIndex(copperAround(open.map(ends::get)))
        return BooleanArray(ends.size) { known[it] ?: checkNotNull(near).contains(ends[it], 1) }
    }

    /** Null where the edge is so near that it depends on the width of the copper. */
    private fun isOnCopper(end: Point): Boolean? {
        // The cut corners of a widened outline are up to a twelfth farther out than round ones.
        val sure = half + half / CORNER + SPARE
        val unsure = half / CORNER + SPARE
        val isInside = fillIndex.contains(end) && cutIndexes.none { it.contains(end) }
        val indexes = cutIndexes + fillIndex
        return when {
            isInside -> if (indexes.none { it.hasSideNear(end, sure) }) true else null
            indexes.none { it.hasSideNear(end, unsure) } -> false
            else -> null
        }
    }

    private fun copperAround(ends: List<Point>): PolygonSet {
        val reach = REACH * half + SPARE
        val windows = ends.map { Box.ofCorners(it, it).inflated(reach) }
        val tree = BoxTree.of(windows)
        fun PolygonSet.around() = PolygonSet(
            polygons.filterTo(ArrayList()) { polygon ->
                var isNear = false
                tree.forEach(polygon.outline.box) { isNear = true }
                isNear
            },
        )
        val copper = PolygonSet()
        for (window in windows) copper.add(PolygonSet(window))
        copper.simplify()
        copper.intersect(fill.around())
        copper.subtract(holes.around())
        copper.subtract(others.around())
        if (half > 0) {
            copper.deflate(half, CornerStyle.CHAMFERED, error)
            copper.inflate(half, CornerStyle.CHAMFERED, error)
        }
        return copper
    }

    private companion object {
        const val CORNER = 10
        const val SPARE = 1000

        /** How many times half the width the copper matters around an end: once to be taken away and once to be put back, and the same to spare. */
        const val REACH = 4
    }
}
