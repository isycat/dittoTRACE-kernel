package dittotrace.board.zones

import dittotrace.geometry.Box
import dittotrace.geometry.IntList
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.distanceTo
import dittotrace.geometry.sortByKeys
import dittotrace.geometry.squaredDistanceTo
import kotlin.math.abs
import kotlin.math.min

/** Two corners that are near each other, by the outlines they are of and their numbers there. */
internal data class CornerPair(val outline: Int, val otherOutline: Int, val corner: Int, val otherCorner: Int) : Comparable<CornerPair> {
    override fun compareTo(other: CornerPair): Int =
        compareValuesBy(this, other, { it.outline }, { it.otherOutline }, { it.corner }, { it.otherCorner })
}

/**
 * Finds corners that stick out towards each other with less than a distance between them. All corners stand in one ring, outline
 * after outline, and also in the order of a curve through the plane that keeps neighbours together.
 */
internal class NearbyCorners(area: PolygonSet, private val distance: Int) {
    private val box: Box = area.box
    private val x: DoubleArray
    private val y: DoubleArray
    private val outline: IntArray
    private val number: IntArray

    /** The first and last corner of each outline. */
    private val firsts = IntArray(area.outlineCount) { NONE }
    private val lasts = IntArray(area.outlineCount) { NONE }

    /** How far each corner is along its outline, by its number there, and last how long the outline is. */
    private val lengths: List<DoubleArray> = area.polygons.map { polygon ->
        val points = polygon.outline.points
        DoubleArray(points.size + 1).also {
            for (i in points.indices) {
                it[i + 1] =
                    it[i] + points[i].distanceTo(points[(i + 1) % points.size])
            }
        }
    }
    private val cells: IntArray

    /** The corners by their place on the curve, the cells there, and where each one is among them. */
    private val order: IntArray
    private val orderCells: IntArray
    private val rank: IntArray

    /** Of [order], those that do not stick out. Only they can be in the way of others. */
    private val inner: IntArray
    private val innerCells: IntArray

    init {
        val corners = IntList()
        val numbers = IntList()
        val points = PointList()
        area.polygons.forEachIndexed { i, polygon ->
            addCorners(polygon.outline) { corner ->
                corners.add(i)
                numbers.add(corner)
                points.add(polygon.outline[corner])
            }
        }
        val kept = IntList(points.size)
        for (i in points.indices) if (points.size == 1 || points[i] != points[if (i == points.lastIndex) 0 else i + 1]) kept.add(i)
        x = DoubleArray(kept.size) { points[kept[it]].x.toDouble() }
        y = DoubleArray(kept.size) { points[kept[it]].y.toDouble() }
        outline = IntArray(kept.size) { corners[kept[it]] }
        number = IntArray(kept.size) { numbers[kept[it]] }
        for (i in kept.indices) {
            if (firsts[outline[i]] == NONE) firsts[outline[i]] = i
            lasts[outline[i]] = i
        }
        cells = IntArray(kept.size) { cellOf(x[it], y[it]) }
        order = inOrder()
        orderCells = IntArray(order.size) { cells[order[it]] }
        rank = IntArray(kept.size).also { for (i in order.indices) it[order[i]] = i }
        inner = order.filter { turn(before(it), it, after(it)) >= 0 }.toIntArray()
        innerCells = IntArray(inner.size) { cells[inner[it]] }
    }

    private fun inOrder(): IntArray {
        val order = IntArray(cells.size) { it }
        order.sortByKeys(LongArray(cells.size) { cells[it].toLong() })
        // Few cells hold more than one corner, and none holds many.
        for (i in 1 until order.size) {
            val corner = order[i]
            var k = i
            while (k > 0 && cells[order[k - 1]] == cells[corner] && compareInCell(order[k - 1], corner) > 0) {
                order[k] = order[k - 1]
                k--
            }
            order[k] = corner
        }
        return order
    }

    private fun compareInCell(a: Int, b: Int): Int {
        if (x[a] != x[b]) return x[a].compareTo(x[b])
        return if (y[a] != y[b]) y[a].compareTo(y[b]) else number[a].compareTo(number[b])
    }

    private inline fun addCorners(line: Polyline, add: (Int) -> Unit) {
        var sum = 0.0
        for (i in line.points.indices) {
            val a = line[i]
            val b = line[(i + 1) % line.size]
            sum += (b.x.toDouble() - a.x) * (b.y.toDouble() + a.y)
        }
        var last: Point? = null
        for (i in line.points.indices) {
            val corner = if (sum > 0) line.lastIndex - i else i
            if (last != null && line[corner].squaredDistanceTo(last) <= SQUARED_SPACING) continue
            add(corner)
            last = line[corner]
        }
    }

    private fun before(i: Int) = if (i == 0) x.lastIndex else i - 1

    private fun after(i: Int) = if (i == x.lastIndex) 0 else i + 1

    private fun turn(a: Int, b: Int, c: Int) = (y[b] - y[a]) * (x[c] - x[b]) - (x[b] - x[a]) * (y[c] - y[b])

    private fun cellOf(px: Double, py: Double): Int {
        val column = (((px - box.left) / box.width).coerceIn(0.0, 1.0) * CELLS).toInt()
        val row = (((py - box.top) / box.height).coerceIn(0.0, 1.0) * CELLS).toInt()
        return spread(column) or (spread(row) shl 1)
    }

    /** Puts a zero before each of the lower 16 bits. */
    private fun spread(bits: Int): Int {
        val byBytes = (bits or (bits shl 8)) and 0x00FF00FF
        val byFours = (byBytes or (byBytes shl 4)) and 0x0F0F0F0F
        val byPairs = (byFours or (byFours shl 2)) and 0x33333333
        val apart = (byPairs or (byPairs shl 1)) and 0x55555555
        return apart
    }

    private fun isInTriangle(p: Int, a: Int, b: Int, c: Int): Boolean =
        (x[c] - x[p]) * (y[a] - y[p]) - (x[a] - x[p]) * (y[c] - y[p]) >= 0 &&
            (x[a] - x[p]) * (y[b] - y[p]) - (x[b] - x[p]) * (y[a] - y[p]) >= 0 &&
            (x[b] - x[p]) * (y[c] - y[p]) - (x[c] - x[p]) * (y[b] - y[p]) >= 0

    /** Whether the corner [b] sticks out between [a] and [c] with nothing in the triangle; of one outline alone with [isAlone]. */
    private fun isEar(a: Int, b: Int, c: Int, isAlone: Boolean): Boolean {
        if (turn(a, b, c) >= 0) return false
        val lowest = cellOf(minOf(x[a], x[b], x[c]), minOf(y[a], y[b], y[c]))
        val highest = cellOf(maxOf(x[a], x[b], x[c]), maxOf(y[a], y[b], y[c]))
        var i = firstInnerFrom(lowest)
        while (i < inner.size && innerCells[i] <= highest) {
            val p = inner[i++]
            val isOther = p != a && p != b && p != c && (!isAlone || outline[p] == outline[b])
            if (isOther && isInTriangle(p, a, b, c)) return false
        }
        return true
    }

    /** The first of [inner] whose cell is not before [cell]. */
    private fun firstInnerFrom(cell: Int): Int {
        var from = 0
        var to = innerCells.size
        while (from < to) {
            val middle = (from + to) ushr 1
            if (innerCells[middle] < cell) from = middle + 1 else to = middle
        }
        return from
    }

    private fun isEarOfOutline(i: Int): Boolean {
        val own = outline[i]
        return isEar(if (i == firsts[own]) lasts[own] else i - 1, i, if (i == lasts[own]) firsts[own] else i + 1, isAlone = true)
    }

    /** The nearest corner to [i] that sticks out and is not just further along the same outline. */
    private fun partner(i: Int): Int {
        val lowest = cellOf(x[i] - distance, y[i] - distance)
        val highest = cellOf(x[i] + distance, y[i] + distance)
        var found = NONE
        var least = distance.toDouble() * distance
        fun offer(p: Int) {
            val dx = x[p] - x[i]
            val dy = y[p] - y[i]
            val squared = dx * dx + dy * dy
            val isNearer = squared > 0 && squared < least
            if (isNearer && !isNearAlong(i, p) && isEarOfOutline(p)) {
                least = squared
                found = p
            }
        }
        var at = rank[i] + 1
        while (at < order.size && orderCells[at] <= highest) offer(order[at++])
        at = rank[i] - 1
        while (at >= 0 && orderCells[at] >= lowest) offer(order[at--])
        return found
    }

    private fun isNearAlong(a: Int, b: Int): Boolean {
        if (outline[a] != outline[b]) return false
        val along = lengths[outline[a]]
        val direct = abs(along[number[a]] - along[number[b]])
        return min(direct, along.last() - direct) < distance
    }

    fun find(): List<CornerPair> {
        val pairs = HashSet<CornerPair>()
        val isTaken = BooleanArray(x.size)
        fun take(i: Int) {
            isTaken[i] = true
            isTaken[before(i)] = true
            isTaken[before(before(i))] = true
            isTaken[after(i)] = true
            isTaken[after(after(i))] = true
        }
        // The corner the ring starts with is only ever the second of a pair.
        for (i in 1 until x.size) {
            val other = if (!isTaken[i] && isEar(before(i), i, after(i), isAlone = false)) partner(i) else NONE
            if (other == NONE) continue
            isTaken[i] = true
            if (!isTaken[other] && pairs.add(CornerPair(outline[i], outline[other], number[i], number[other]))) {
                take(i)
                take(other)
            }
        }
        return pairs.sorted()
    }

    private companion object {
        const val NONE = -1
        const val CELLS = 32767.0

        /** Corners of one outline that are nearer to each other than 50 are one. */
        const val SQUARED_SPACING = 50L * 50
    }
}
