package dittotrace.geometry

/** Points nearer to each other than this are one corner to a triangulation: 50 nm on a board. */
internal const val SPACING = 50

/**
 * Corners of polygons, linked in rings and, beside that, in the order of a curve through the plane that keeps neighbours
 * together. A corner is a row of these arrays.
 */
internal class VertexRing {
    var size = 0
        private set
    var number = IntArray(FIRST_ROOM)
        private set
    var x = DoubleArray(FIRST_ROOM)
        private set
    var y = DoubleArray(FIRST_ROOM)
        private set
    var next = IntArray(FIRST_ROOM)
        private set
    var previous = IntArray(FIRST_ROOM)
        private set
    var place = IntArray(FIRST_ROOM)
        private set
    var nextPlace = IntArray(FIRST_ROOM)
        private set
    var previousPlace = IntArray(FIRST_ROOM)
        private set

    /** The corner found inside this one's ear the last time, which is mostly still there. */
    internal var blocker = IntArray(FIRST_ROOM)
    internal var isIndexed = BooleanArray(FIRST_ROOM)

    // The corners that can block an ear, by their place on the curve, with their coordinates beside them.
    internal var blockers = IntArray(0)
    internal var blockerPlaces = IntArray(0)
    var hasBlockers = false
        internal set

    var box = Box.EMPTY

    // Building.

    /** Links [points] into a ring, last to first where [isTurned], and returns its last corner or [NONE]. */
    fun add(points: PointList, base: Int, isTurned: Boolean): Int {
        var last = NONE
        for (i in points.indices) {
            val index = if (isTurned) points.lastIndex - i else i
            val p = points[index]
            if (last != NONE) {
                val dx = p.x - x[last]
                val dy = p.y - y[last]
                if (dx * dx + dy * dy <= SPACING * SPACING) continue
            }
            last = add(p, base + index, last)
        }
        if (last != NONE && next[last] != last && isSame(last, next[last])) remove(next[last])
        return last
    }

    /** Adds a corner after [after], or in a ring of its own. */
    fun add(p: Point, number: Int, after: Int): Int = add(p.x.toDouble(), p.y.toDouble(), number).also { link(it, after) }

    private fun link(v: Int, after: Int) {
        if (after == NONE) {
            next[v] = v
            previous[v] = v
        } else {
            next[v] = next[after]
            previous[v] = after
            previous[next[after]] = v
            next[after] = v
        }
    }

    internal fun add(px: Double, py: Double, pointNumber: Int): Int {
        if (size == x.size) grow()
        val v = size++
        x[v] = px
        y[v] = py
        number[v] = pointNumber
        place[v] = NONE
        nextPlace[v] = NONE
        previousPlace[v] = NONE
        blocker[v] = NONE
        isIndexed[v] = false
        return v
    }

    private fun grow() {
        val room = size * 2
        number = number.copyOf(room)
        x = x.copyOf(room)
        y = y.copyOf(room)
        next = next.copyOf(room)
        previous = previous.copyOf(room)
        place = place.copyOf(room)
        nextPlace = nextPlace.copyOf(room)
        previousPlace = previousPlace.copyOf(room)
        blocker = blocker.copyOf(room)
        isIndexed = isIndexed.copyOf(room)
    }

    fun remove(v: Int) {
        previous[next[v]] = previous[v]
        next[previous[v]] = next[v]
        if (previousPlace[v] != NONE) nextPlace[previousPlace[v]] = nextPlace[v]
        if (nextPlace[v] != NONE) previousPlace[nextPlace[v]] = previousPlace[v]
        next[v] = NONE
        previous[v] = NONE
        nextPlace[v] = NONE
        previousPlace[v] = NONE
    }

    /** Cuts a ring along the line from [a] to [b], with new corners on the other side of it; joins two rings the same way. */
    fun split(a: Int, b: Int): Int {
        val a2 = add(x[a], y[a], number[a])
        val b2 = add(x[b], y[b], number[b])
        val after = next[a]
        val before = previous[b]
        next[a] = b
        previous[b] = a
        next[a2] = after
        previous[after] = a2
        next[b2] = a2
        previous[a2] = b2
        next[before] = b2
        previous[b2] = before
        return b2
    }

    /** Makes two rings of one that goes through the same point at [a] and [b]. */
    fun exchange(a: Int, b: Int) {
        next[a] = next[b].also { next[b] = next[a] }
        previous[next[a]] = a
        previous[next[b]] = b
    }

    inline fun forEach(start: Int, action: (Int) -> Unit) {
        var v = start
        do {
            action(v)
            v = next[v]
        } while (v != start)
    }

    fun hasAtLeast(start: Int, count: Int): Boolean {
        var v = start
        for (i in 1 until count) {
            v = next[v]
            if (v == start) return false
        }
        return true
    }

    fun isSame(a: Int, b: Int) = x[a] == x[b] && y[a] == y[b]

    fun squaredDistance(a: Int, b: Int): Double {
        val dx = x[a] - x[b]
        val dy = y[a] - y[b]
        return dx * dx + dy * dy
    }

    /** Twice the area of a triangle, below zero for one that turns the way of the ring. */
    fun area(a: Int, b: Int, c: Int): Double = area(x[a], y[a], x[b], y[b], x[c], y[c])

    internal fun area(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double =
        (by - ay) * (cx - bx) - (bx - ax) * (cy - by)
}

private const val FIRST_ROOM = 16
