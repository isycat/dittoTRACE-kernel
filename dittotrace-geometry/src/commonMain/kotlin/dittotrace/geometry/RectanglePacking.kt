package dittotrace.geometry

import kotlin.math.sqrt

/**
 * Places for rectangles of [sizes] in which none covers another, close together from the origin on, in about the shape of a square.
 * One without an area is at the origin.
 */
fun packed(sizes: List<Point>): List<Point> {
    val places = MutableList(sizes.size) { Point.ZERO }
    val filled = sizes.indices.filter { sizes[it].x > 0 && sizes[it].y > 0 }
    if (filled.isEmpty()) return places
    fun size(i: Int) = sizes[i]
    val orders = listOf<Comparator<Int>>(
        compareByDescending { size(it).x.toLong() * size(it).y },
        compareByDescending { size(it).x.toLong() + size(it).y },
        compareByDescending { maxOf(size(it).x, size(it).y) },
        compareByDescending { size(it).x },
        compareByDescending { size(it).y },
        compareByDescending { i -> size(i).let { maxOf(it.x, it.y).toDouble() / minOf(it.x, it.y) * it.x * it.y } },
    ).map { filled.sortedWith(it) }.distinct()
    val spaces = Spaces(sizes)
    val area = filled.sumOf { size(it).x.toDouble() * size(it).y }
    var side = maxOf(sqrt(area).toLong(), filled.maxOf { maxOf(size(it).x, size(it).y) }.toLong())
    while (true) {
        val best = orders.mapNotNull { order -> spaces.leastBin(order, side)?.let { order to it } }.minByOrNull { (_, bin) -> bin.area }
        if (best != null) {
            check(spaces.fit(best.first, best.second) { i, at -> places[i] = at })
            return places
        }
        side += side / GROWTH + 1
    }
}

private data class Bin(val width: Long, val height: Long) {
    val area: Double get() = width.toDouble() * height
}

/** The empty rectangles that are left of a bin as others are put into it: each takes the corner of one, and leaves at most two. */
private class Spaces(private val sizes: List<Point>) {
    private class Space(val x: Long, val y: Long, val width: Long, val height: Long)

    private val free = ArrayList<Space>()

    /** Puts all of [order] into [bin], and says whether there is room. */
    fun fit(order: List<Int>, bin: Bin, placed: (Int, Point) -> Unit = { _, _ -> }): Boolean {
        free.clear()
        free += Space(0, 0, bin.width, bin.height)
        for (i in order) placed(i, put(sizes[i]) ?: return false)
        return true
    }

    /** The place that [size] gets, in the last made of the spaces that it fits into. */
    private fun put(size: Point): Point? {
        val at = free.indexOfLast { it.width >= size.x && it.height >= size.y }
        if (at < 0) return null
        val space = free[at]
        free[at] = free.last()
        free.removeLast()
        val right = space.width - size.x
        val below = space.height - size.y
        // The larger part of what is left stays whole, and the smaller is filled first.
        val (large, small) = if (right > below) {
            Space(space.x + size.x, space.y, right, space.height) to Space(space.x, space.y + size.y, size.x.toLong(), below)
        } else {
            Space(space.x, space.y + size.y, space.width, below) to Space(space.x + size.x, space.y, right, size.y.toLong())
        }
        for (left in listOf(large, small)) if (left.width > 0 && left.height > 0) free += left
        return Point(space.x.toInt(), space.y.toInt())
    }

    /** The least bin found that holds all of [order], made narrower and then lower from a square of [side]. Null where that is too small. */
    fun leastBin(order: List<Int>, side: Long): Bin? {
        val square = shrunk(order, side) { Bin(it, it) } ?: return null
        val narrow = shrunk(order, square) { Bin(it, square) } ?: square
        return Bin(narrow, shrunk(order, square) { Bin(narrow, it) } ?: square)
    }

    /** The least length up to [most] found by halving steps for which the bin holds all. */
    private fun shrunk(order: List<Int>, most: Long, bin: (Long) -> Bin): Long? {
        var length = most / 2
        var step = length / 2
        var best: Long? = null
        while (length in 1..most) {
            if (fit(order, bin(length))) {
                best = minOf(length, best ?: length)
                if (step <= 1) break
                length -= step
            } else {
                length += maxOf(step, 1)
            }
            step /= 2
        }
        return best ?: most.takeIf { fit(order, bin(most)) }
    }
}

/** A bin that is too small grows by one part in this many. */
private const val GROWTH = 5
