package dittotrace.geometry

import dittotrace.maths.rescale

/**
 * A polygon set cut into rows, for asking about many points or shapes: only the sides in their rows are looked at. The rows are so
 * high that a side is in two or three of them on average. The set must not change while this is in use.
 */
class RowIndex(set: PolygonSet) {
    private val outlineCount = set.polygons.size
    private val box = set.box

    /** A corner of each polygon. */
    private val corners = set.polygons.mapNotNull { polygon -> polygon.outline.takeIf { it.size > 0 }?.get(0) }
    private val rowCount: Int
    private val top: Long
    private val rowHeight: Long

    /** Where the sides of each row start in [starts], [ends] and [owners]. Those that reach farthest to the right come first. */
    private val rowStarts: IntArray
    private val starts: LongArray
    private val ends: LongArray

    /** The outline that each side belongs to, twice, and one more for a side of a hole. */
    private val owners: IntArray

    init {
        val sides = Sides(set)
        val count = sides.owners.size
        val box = sides.ends.box
        top = if (count == 0) 0 else box.top.toLong()
        val steepness = (0 until count).sumOf { sides.bottom(it) - sides.top(it) }
        rowHeight = maxOf(1L, (box.height + MOST_ROWS - 1) / MOST_ROWS, steepness / (ROWS_OF_SIDE * maxOf(count, 1)))
        rowCount = (box.height / rowHeight + 1).toInt()
        rowStarts = IntArray(rowCount + 1)
        for (side in 0 until count) for (row in rowOf(sides.top(side))..rowOf(sides.bottom(side))) rowStarts[row + 1]++
        for (row in 1..rowCount) rowStarts[row] += rowStarts[row - 1]
        starts = LongArray(rowStarts[rowCount])
        ends = LongArray(starts.size)
        owners = IntArray(starts.size)
        val filled = rowStarts.copyOf()
        for (side in sides.fromTheRight()) {
            for (row in rowOf(sides.top(side))..rowOf(sides.bottom(side))) {
                val at = filled[row]++
                starts[at] = sides.ends[2 * side].packed
                ends[at] = sides.ends[2 * side + 1].packed
                owners[at] = sides.owners[side]
            }
        }
    }

    /** The sides of a polygon set in one list. */
    private class Sides(set: PolygonSet) {
        val ends = PointList()
        val owners = IntList()

        init {
            set.polygons.forEachIndexed { p, polygon -> polygon.contours.forEachIndexed { c, line -> add(line, 2 * p + minOf(c, 1)) } }
        }

        private fun add(line: Polyline, owner: Int) {
            if (line.size < LEAST_TO_TIDY) return
            for (i in 0 until line.size) {
                ends.add(line[i])
                ends.add(line[if (i == line.lastIndex) 0 else i + 1])
                owners.add(owner)
            }
        }

        fun top(side: Int): Long = minOf(ends[2 * side].y, ends[2 * side + 1].y).toLong()

        fun bottom(side: Int): Long = maxOf(ends[2 * side].y, ends[2 * side + 1].y).toLong()

        fun fromTheRight(): IntArray {
            val keys = LongArray(owners.size) { -maxOf(ends[2 * it].x, ends[2 * it + 1].x).toLong() }
            return IntArray(owners.size) { it }.also { it.sortByKeys(keys) }
        }
    }

    private fun rowOf(y: Long): Int = ((y - top) / rowHeight).coerceIn(0L, rowCount - 1L).toInt()

    /** Whether [p] is in one of the polygons and not in a hole of it, or, for more than a unit, within [accuracy] of an outline. */
    fun contains(p: Point, accuracy: Int = 0): Boolean {
        if (owners.isEmpty()) return false
        return isInside(p) || (accuracy > 1 && isNearOutline(p, accuracy))
    }

    private fun isInside(p: Point): Boolean {
        // One bit for each outline tells whether a line to the right of the point has crossed it an odd number of times.
        var odd = 0L
        val more = if (outlineCount > Long.SIZE_BITS) LongArray(outlineCount / Long.SIZE_BITS + 1) else null
        val row = rowOf(p.y.toLong())
        for (k in rowStarts[row] until rowStarts[row + 1]) {
            val a = Point(starts[k])
            val b = Point(ends[k])
            if (maxOf(a.x, b.x) < p.x) break
            if (!isRightOf(p, a, b)) continue
            val outline = owners[k] / 2
            val bit = 1L shl outline
            if (more == null) {
                odd = odd xor bit
            } else {
                val word = outline / Long.SIZE_BITS
                more[word] = more[word] xor bit
            }
        }
        return odd != 0L || (more != null && more.any { it != 0L })
    }

    /** Whether the side from [a] to [b] crosses the line from [p] to the right. */
    private fun isRightOf(p: Point, a: Point, b: Point): Boolean = (a.y >= p.y) != (b.y >= p.y) &&
        p.x.toLong() - a.x < rescale(b.x.toLong() - a.x, p.y.toLong() - a.y, b.y.toLong() - a.y)

    /** Whether [p] is on the area or on a side of it. */
    fun covers(p: Point): Boolean = contains(p) || anySide(Box(p.x, p.y, p.x, p.y)) { it.squaredDistanceTo(p) == 0L }

    /** Whether [shape] touches the area. */
    fun meets(shape: Shape): Boolean = when (shape) {
        NoShape -> false
        is CompoundShape -> shape.parts.any(::meets)
        is PolygonSet -> meets(shape)
        // A shape that no side touches is all inside or all outside, so one place on it tells which.
        else -> anySide(shape.box) { shape.collides(it) } || contains(shape.somePlace())
    }

    /** Where no sides touch, each polygon is all inside or all outside of the other set, so one corner of it tells which. */
    private fun meets(other: PolygonSet): Boolean = box.intersects(other.box) && (
        other.polygons.any { polygon -> polygon.contours.any(::anySideMeets) } ||
            other.polygons.any { it.outline.size > 0 && contains(it.outline[0]) } || corners.any { it in other.box && other.contains(it) }
        )

    private fun anySideMeets(line: Polyline): Boolean {
        for (i in 0 until line.segmentCount) {
            val side = line.segment(i)
            val reach = Box.ofCorners(side.a, side.b)
            if (reach.intersects(box) && anySide(reach) { it.squaredDistanceTo(side) == 0L }) return true
        }
        return false
    }

    /** Whether a side of an outline or of a hole is within [distance] of [p]. */
    fun hasSideNear(p: Point, distance: Int): Boolean =
        anySide(Box.ofCorners(p, p).inflated(distance)) { it.squaredDistanceTo(p) <= distance.toLong() * distance }

    /** Whether [shape] lies wholly in the area, touching no side of it. */
    fun holds(shape: Shape): Boolean = !anySide(shape.box) { shape.collides(it) } && contains(shape.somePlace())

    private inline fun anySide(box: Box, test: (Segment) -> Boolean): Boolean {
        if (owners.isEmpty()) return false
        val first = rowOf(box.top.toLong())
        for (row in first..rowOf(box.bottom.toLong())) {
            for (k in rowStarts[row] until rowStarts[row + 1]) {
                val a = Point(starts[k])
                val b = Point(ends[k])
                if (maxOf(a.x, b.x) < box.left) break
                val isNear = minOf(a.x, b.x) <= box.right &&
                    minOf(a.y, b.y) <= box.bottom && maxOf(a.y, b.y) >= box.top
                if (isNear && test(Segment(a, b))) return true
            }
        }
        return false
    }

    private fun isNearOutline(p: Point, accuracy: Int): Boolean {
        val limit = accuracy.toLong() * accuracy
        for (row in rowOf(p.y.toLong() - accuracy)..rowOf(p.y.toLong() + accuracy)) {
            for (k in rowStarts[row] until rowStarts[row + 1]) {
                val line = Segment(Point(starts[k]), Point(ends[k]))
                if (maxOf(line.a.x, line.b.x) < p.x.toLong() - accuracy) break
                if (owners[k] % 2 == 0 && line.a.y != line.b.y && line.squaredDistanceTo(p) <= limit) return true
            }
        }
        return false
    }

    private companion object {
        const val MOST_ROWS = 65536

        /** How many rows more than one a side is in on average. */
        const val ROWS_OF_SIDE = 2
    }
}
