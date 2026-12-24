package dittotrace.geometry

import dittotrace.maths.rescale
import kotlin.math.sqrt

/**
 * A polygon set cut into rows, for asking about many points or shapes: only the sides in their rows are looked at. The set
 * must not change while this is in use.
 */
class RowIndex(set: PolygonSet) {
    private val outlineCount = set.polygons.size
    private val ends = PointList()
    private val outlines = IntList()
    private val holeSides = IntList()
    private val rowCount: Int
    private val top: Long
    private val rowHeight: Long

    /** Where the sides of each row start in [rowSides]. */
    private val rowStarts: IntArray
    private val rowSides: IntArray

    init {
        set.polygons.forEachIndexed { p, polygon -> polygon.contours.forEachIndexed { c, line -> addSides(line, p, c > 0) } }
        val count = outlines.size
        val box = ends.box
        top = if (count == 0) 0 else box.top.toLong()
        rowCount = if (box.height == 0L) 1 else sqrt(count.toDouble()).toInt().coerceIn(1, MOST_ROWS)
        rowHeight = maxOf(1L, (box.height + rowCount - 1) / rowCount)
        rowStarts = IntArray(rowCount + 1)
        forEachRowOfSide { row, _ -> rowStarts[row + 1]++ }
        for (row in 1..rowCount) rowStarts[row] += rowStarts[row - 1]
        rowSides = IntArray(rowStarts[rowCount])
        val filled = rowStarts.copyOf()
        forEachRowOfSide { row, side -> rowSides[filled[row]++] = side }
    }

    private fun addSides(line: Polyline, outline: Int, isHole: Boolean) {
        if (line.size < 3) return
        for (i in line.indices) {
            val side = Segment(line[i], line[if (i == line.lastIndex) 0 else i + 1])
            ends.add(side.a)
            ends.add(side.b)
            outlines.add(outline)
            holeSides.add(if (isHole) 1 else 0)
        }
    }

    private inline fun forEachRowOfSide(action: (Int, Int) -> Unit) {
        for (side in 0 until outlines.size) {
            val from = ends[2 * side].y
            val to = ends[2 * side + 1].y
            for (row in rowOf(minOf(from, to).toLong())..rowOf(maxOf(from, to).toLong())) action(row, side)
        }
    }

    private fun rowOf(y: Long): Int = ((y - top) / rowHeight).coerceIn(0L, rowCount - 1L).toInt()

    /** Whether [p] is in one of the polygons and not in a hole of it, or, for more than a unit, within [accuracy] of an outline. */
    fun contains(p: Point, accuracy: Int = 0): Boolean {
        if (outlines.isEmpty()) return false
        return isInside(p) || (accuracy > 1 && isNearOutline(p, accuracy))
    }

    private fun isInside(p: Point): Boolean {
        // One bit for each outline tells whether a line to the right of the point has crossed it an odd number of times.
        var odd = 0L
        val more = if (outlineCount > Long.SIZE_BITS) LongArray(outlineCount / Long.SIZE_BITS + 1) else null
        val row = rowOf(p.y.toLong())
        for (k in rowStarts[row] until rowStarts[row + 1]) {
            val a = ends[2 * rowSides[k]]
            val b = ends[2 * rowSides[k] + 1]
            if ((a.y >= p.y) == (b.y >= p.y)) continue
            val across = rescale(b.x.toLong() - a.x, p.y.toLong() - a.y, b.y.toLong() - a.y)
            if (p.x.toLong() - a.x >= across) continue
            val outline = outlines[rowSides[k]]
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

    /** Whether [p] is on the area or on a side of it. */
    fun covers(p: Point): Boolean = contains(p) || anySide(Box(p.x, p.y, p.x, p.y)) { it.squaredDistanceTo(p) == 0L }

    /** Whether [shape] touches the area. */
    fun meets(shape: Shape): Boolean = when (shape) {
        NoShape -> false
        is CompoundShape -> shape.parts.any(::meets)
        // A shape that no side touches is all inside or all outside, so one place on each of its pieces tells which.
        is PolygonSet -> anySide(shape.box) { shape.collides(it) } || shape.polygons.any { it.outline.size > 0 && contains(it.outline[0]) }
        else -> anySide(shape.box) { shape.collides(it) } || contains(shape.somePlace())
    }

    private fun Shape.somePlace(): Point = when (this) {
        is ThickSegment -> segment.a
        is Arc -> start
        is Ellipse -> start
        is Polyline -> this[0]
        else -> center
    }

    private inline fun anySide(box: Box, test: (Segment) -> Boolean): Boolean {
        if (outlines.isEmpty()) return false
        val first = rowOf(box.top.toLong())
        for (row in first..rowOf(box.bottom.toLong())) {
            for (k in rowStarts[row] until rowStarts[row + 1]) {
                val a = ends[2 * rowSides[k]]
                val b = ends[2 * rowSides[k] + 1]
                val isNear = minOf(a.x, b.x) <= box.right && maxOf(a.x, b.x) >= box.left &&
                    minOf(a.y, b.y) <= box.bottom && maxOf(a.y, b.y) >= box.top
                if (isNear && test(Segment(a, b))) return true
            }
        }
        return false
    }

    private fun isNearOutline(p: Point, accuracy: Int): Boolean {
        val limit = accuracy.toLong() * accuracy
        for (k in rowStarts[rowOf(p.y.toLong() - accuracy)] until rowStarts[rowOf(p.y.toLong() + accuracy) + 1]) {
            val side = rowSides[k]
            val line = Segment(ends[2 * side], ends[2 * side + 1])
            if (holeSides[side] == 0 && line.a.y != line.b.y && line.squaredDistanceTo(p) <= limit) return true
        }
        return false
    }

    private companion object {
        const val MOST_ROWS = 65536
    }
}
