package dittotrace.geometry

import kotlin.math.abs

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
    private var blocker = IntArray(FIRST_ROOM)
    private var isIndexed = BooleanArray(FIRST_ROOM)

    // The corners that can block an ear, by their place on the curve, with their coordinates beside them.
    private var blockers = IntArray(0)
    private var blockerPlaces = IntArray(0)
    var hasBlockers = false
        private set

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

    private fun add(px: Double, py: Double, pointNumber: Int): Int {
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

    // Measures.

    fun isSame(a: Int, b: Int) = x[a] == x[b] && y[a] == y[b]

    fun squaredDistance(a: Int, b: Int): Double {
        val dx = x[a] - x[b]
        val dy = y[a] - y[b]
        return dx * dx + dy * dy
    }

    /** Twice the area of a triangle, below zero for one that turns the way of the ring. */
    fun area(a: Int, b: Int, c: Int): Double = area(x[a], y[a], x[b], y[b], x[c], y[c])

    private fun area(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double =
        (by - ay) * (cx - bx) - (bx - ax) * (cy - by)

    /** The area of the ring from [start] on to [end], closed with a straight line. */
    fun ringArea(start: Int, end: Int = start): Double {
        var v = start
        var sum = 0.0
        do {
            val n = next[v]
            sum += (x[v] + x[n]) * (y[n] - y[v])
            v = n
        } while (v != start && v != end)
        if (v != start) sum += (x[v] + x[start]) * (y[start] - y[v])
        return sum / 2
    }

    private fun isInTriangle(p: Int, ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Boolean {
        val px = x[p]
        val py = y[p]
        return (cx - px) * (ay - py) - (ax - px) * (cy - py) >= 0 && (ax - px) * (by - py) - (bx - px) * (ay - py) >= 0 &&
            (bx - px) * (cy - py) - (cx - px) * (by - py) >= 0
    }

    private fun isInTriangle(p: Int, a: Int, b: Int, c: Int) = isInTriangle(p, x[a], y[a], x[b], y[b], x[c], y[c])

    fun crosses(a: Int, b: Int, c: Int, d: Int): Boolean {
        val first = sign(area(a, b, c))
        val second = sign(area(a, b, d))
        val third = sign(area(c, d, a))
        val fourth = sign(area(c, d, b))
        return (first != second && third != fourth) || (first == 0 && isBetween(a, c, b)) || (second == 0 && isBetween(a, d, b)) ||
            (third == 0 && isBetween(c, a, d)) || (fourth == 0 && isBetween(c, b, d))
    }

    private fun sign(value: Double) = when {
        value > 0 -> 1
        value < 0 -> -1
        else -> 0
    }

    private fun isBetween(a: Int, p: Int, b: Int) =
        x[p] <= maxOf(x[a], x[b]) && x[p] >= minOf(x[a], x[b]) && y[p] <= maxOf(y[a], y[b]) && y[p] >= minOf(y[a], y[b])

    // Where a hole was joined to the outline two corners share each end of the bridge. The way around the polygon is then
    // the one on this side of the bridge.

    fun outlineNext(v: Int): Int {
        val n = next[v]
        if (y[v] != y[n]) return n
        for (twin in intArrayOf(nextPlace[v], previousPlace[v])) {
            if (twin != NONE && isSame(v, twin) &&
                isSame(n, previous[twin])
            ) {
                return next[twin]
            }
        }
        return n
    }

    fun outlinePrevious(v: Int): Int {
        val p = previous[v]
        if (y[v] != y[p]) return p
        for (twin in intArrayOf(nextPlace[v], previousPlace[v])) if (twin != NONE && isSame(v, twin)) return previous[twin]
        return p
    }

    /** Whether the line from [a] towards [b] starts out inside the polygon. */
    fun isLocallyInside(a: Int, b: Int): Boolean {
        val after = outlineNext(a)
        val before = outlinePrevious(a)
        return if (area(before, a, after) < 0) {
            area(a, b, after) >= 0 && area(a, before, b) >= 0
        } else {
            area(a, b, before) < 0 || area(a, after, b) < 0
        }
    }

    fun isMiddleInside(a: Int, b: Int): Boolean {
        val px = (x[a] + x[b]) / 2
        val py = (y[a] + y[b]) / 2
        var isInside = false
        forEach(a) { v ->
            val n = next[v]
            if ((y[v] > py) != (y[n] > py) && px < (x[n] - x[v]) * (py - y[v]) / (y[n] - y[v]) + x[v]) isInside = !isInside
        }
        return isInside
    }

    // The order along the curve.

    fun placeOf(px: Double, py: Double): Int {
        val column = (((px - box.left) / box.width).coerceIn(0.0, 1.0) * CELLS).toInt()
        val row = (((py - box.top) / box.height).coerceIn(0.0, 1.0) * CELLS).toInt()
        return spread(column) or (spread(row) shl 1)
    }

    /** Calls [action] with all corners not further than [reach] from [v] in either direction, and some that are. */
    inline fun forEachNear(v: Int, reach: Int, action: (Int) -> Unit) {
        val highest = placeOf(x[v] + reach, y[v] + reach)
        val lowest = placeOf(x[v] - reach, y[v] - reach)
        var p = nextPlace[v]
        while (p != NONE && place[p] <= highest) {
            action(p)
            p = nextPlace[p]
        }
        p = previousPlace[v]
        while (p != NONE && place[p] >= lowest) {
            action(p)
            p = previousPlace[p]
        }
    }

    /** Puts a zero before each of the lower 16 bits. */
    private fun spread(bits: Int): Int {
        var v = bits
        v = (v or (v shl 8)) and 0x00FF00FF
        v = (v or (v shl 4)) and 0x0F0F0F0F
        v = (v or (v shl 2)) and 0x33333333
        return (v or (v shl 1)) and 0x55555555
    }

    /** Drops repeated corners and links the rest of the ring along the curve. */
    fun updateOrder(start: Int) {
        var v = next[start]
        while (v != start) {
            if (isSame(v, next[v])) {
                v = previous[v]
                remove(next[v])
                if (v == next[v]) break
            }
            setPlace(v)
            v = next[v]
        }
        setPlace(start)
        val list = IntList()
        forEach(start) { list.add(it) }
        val rows = list.toIntArray()
        val order = IntArray(rows.size) { it }
        order.sortByKeys(LongArray(rows.size) { number[rows[it]].toLong() })
        // Corners of one cell go by their place in it, and those of one point by their number, which the first sort settled.
        order.sortByKeys(LongArray(rows.size) { (x[rows[it]].toLong() shl WORD_BITS) + y[rows[it]].toLong() })
        order.sortByKeys(LongArray(rows.size) { place[rows[it]].toLong() })
        var before = NONE
        for (i in order) {
            val row = rows[i]
            blocker[row] = NONE
            if (before != NONE) nextPlace[before] = row
            previousPlace[row] = before
            before = row
        }
        nextPlace[before] = NONE
    }

    private fun setPlace(v: Int) {
        if (place[v] == NONE) place[v] = placeOf(x[v], y[v])
    }

    fun hasTwinInOrder(v: Int): Boolean =
        (nextPlace[v] != NONE && isSame(v, nextPlace[v])) || (previousPlace[v] != NONE && isSame(v, previousPlace[v]))

    /** The two corners at the point of [v] that make two sound rings when they are told apart, or null. */
    fun twin(v: Int): Pair<Int, Int>? {
        var a = v
        while (previousPlace[a] != NONE && isSame(previousPlace[a], v)) a = previousPlace[a]
        val b = nextPlace[a]
        if (b == NONE || !isSame(b, v) || (nextPlace[b] != NONE && isSame(nextPlace[b], v))) return null
        if (next[a] == b || previous[a] == b || ringArea(a, b) < 0 || ringArea(b, a) < 0) return null
        return a to b
    }

    // Ears.

    fun isEar(b: Int): Boolean {
        val a = previous[b]
        val c = next[b]
        if (area(a, b, c) >= 0) return false
        val known = blocker[b]
        if (known != NONE && next[known] != NONE && blocks(known, a, b, c)) return false
        val lowest = placeOf(minOf(x[a], x[b], x[c]), minOf(y[a], y[b], y[c]))
        val highest = placeOf(maxOf(x[a], x[b], x[c]), maxOf(y[a], y[b], y[c]))
        val found = if (hasBlockers) indexedBlocker(a, b, c, lowest, highest) else linkedBlocker(a, b, c, lowest, highest)
        if (found == NONE) return true
        blocker[b] = found
        return false
    }

    private fun blocks(p: Int, a: Int, b: Int, c: Int) = p != a && p != c && isInTriangle(p, a, b, c) && area(previous[p], p, next[p]) >= 0

    private fun linkedBlocker(a: Int, b: Int, c: Int, lowest: Int, highest: Int): Int {
        var p = nextPlace[b]
        while (p != NONE && place[p] <= highest) {
            if (blocks(p, a, b, c)) return p
            p = nextPlace[p]
        }
        p = previousPlace[b]
        while (p != NONE && place[p] >= lowest) {
            if (blocks(p, a, b, c)) return p
            p = previousPlace[p]
        }
        return NONE
    }

    private fun indexedBlocker(a: Int, b: Int, c: Int, lowest: Int, highest: Int): Int {
        var from = 0
        var to = blockers.size
        while (from < to) {
            val middle = (from + to) ushr 1
            if (blockerPlaces[middle] < lowest) from = middle + 1 else to = middle
        }
        while (from < blockers.size && blockerPlaces[from] <= highest) {
            val p = blockers[from++]
            // Corners that were clipped stay in the index without a neighbour.
            if (next[p] != NONE && blocks(p, a, b, c)) return p
        }
        return NONE
    }

    /** Only corners that turn inwards can block an ear, so where there are many corners those get an index of their own. */
    fun indexBlockers(start: Int) {
        val found = IntList()
        forEach(start) { v ->
            isIndexed[v] = area(previous[v], v, next[v]) >= 0
            if (isIndexed[v]) {
                setPlace(v)
                found.add(v)
            }
        }
        val order = IntArray(found.size) { it }
        order.sortByKeys(LongArray(found.size) { place[found[it]].toLong() })
        blockers = IntArray(found.size) { found[order[it]] }
        blockerPlaces = IntArray(found.size) { place[blockers[it]] }
        hasBlockers = true
    }

    fun dropBlockers() {
        hasBlockers = false
    }

    /** Whether clipping made [v] turn inwards after the index was made. */
    fun isNewBlocker(v: Int): Boolean = !isIndexed[v] && area(previous[v], v, next[v]) >= 0

    // Cleaning. These return a corner that is left, or NONE where nothing changed.

    /** Removes corners that repeat the one before them, from [start] to [end], and returns the end. */
    fun dropRepeats(start: Int, end: Int): Int {
        var last = end
        var v = start
        while (true) {
            if (isSame(v, next[v])) {
                if (next[v] == last) last = v
                remove(next[v])
                if (v == next[v]) return v
                v = previous[v]
            } else {
                v = next[v]
                if (v == last) return last
            }
        }
    }

    /** Removes places where the ring goes out to a point and back the same way. */
    fun removeSpikes(start: Int): Int {
        if (next[start] == previous[start]) return NONE
        var left = NONE
        var v = start
        var steps = 2 * size
        while (steps-- > 0 && next[v] != previous[v]) {
            if (isSame(previous[v], next[v])) {
                left = previous[v]
                remove(next[v])
                remove(v)
                v = left
            } else {
                v = next[v]
            }
        }
        return left
    }

    /** Removes corners nearer than [SPACING] to the one before. */
    fun mergeNear(start: Int): Int {
        if (next[start] == previous[start]) return NONE
        var left = NONE
        var v = start
        var after = next[v]
        do {
            if (squaredDistance(v, after) < SPACING * SPACING) {
                left = v
                if (after == start) {
                    remove(start)
                    break
                }
                after = next[after]
                remove(next[v])
            } else {
                v = after
                after = next[after]
            }
        } while (v != start)
        return left
    }

    /** Removes corners less than [SPACING] off the straight line past them, as long as that hardly changes the area. */
    fun straighten(from: Int): Int {
        if (next[from] == previous[from]) return NONE
        // A corner of the hull is one that stays.
        var start = from
        var count = 0
        forEach(from) { v ->
            count++
            if (x[v] > x[start] || (x[v] == x[start] && y[v] > y[start])) start = v
        }
        if (count < LEAST_TO_STRAIGHTEN) return NONE
        val budget = minOf(abs(ringArea(start)) * AREA_SHARE, LARGEST_AREA_CHANGE)
        var used = 0.0
        var removed = 0
        val run = IntList()
        var anchor = start
        do {
            var end = next[anchor]
            run.clear()
            while (end != start && run.size < LONGEST_RUN && count - removed >= 4) {
                val after = next[end]
                if (isSame(anchor, after) || !isEmptyTriangle(anchor, end, after)) break
                val change = area(anchor, end, after) / 2
                if (abs(used + change) > budget || !isBeside(end, anchor, after)) break
                // The whole run is measured against the longer line again, so that the order does not matter.
                if (!run.all { isBeside(it, anchor, after) }) break
                used += change
                run.add(end)
                remove(end)
                removed++
                end = after
            }
            anchor = end
        } while (anchor != start)
        return if (removed > 0) start else NONE
    }

    private fun isBeside(p: Int, a: Int, b: Int): Boolean {
        val dx = x[b] - x[a]
        val dy = y[b] - y[a]
        val px = x[p] - x[a]
        val py = y[p] - y[a]
        val squared = dx * dx + dy * dy
        if (squared <= 0.0) return px * px + py * py <= SPACING * SPACING
        val along = dx * px + dy * py
        if (along < 0.0 || along > squared) return false
        val cross = dx * py - dy * px
        return cross * cross <= SPACING * SPACING * squared
    }

    /** Whether no other corner is in the triangle or on its sides. */
    private fun isEmptyTriangle(a: Int, b: Int, c: Int): Boolean {
        val isTurned = area(a, b, c) > 0
        val first = if (isTurned) c else a
        val third = if (isTurned) a else c
        val lowest = placeOf(minOf(x[a], x[b], x[c]), minOf(y[a], y[b], y[c]))
        val highest = placeOf(maxOf(x[a], x[b], x[c]), maxOf(y[a], y[b], y[c]))
        var p = nextPlace[b]
        while (p != NONE && place[p] <= highest) {
            if (p != a && p != c && isInTriangle(p, first, b, third)) return false
            p = nextPlace[p]
        }
        p = previousPlace[b]
        while (p != NONE && place[p] >= lowest) {
            if (p != a && p != c && isInTriangle(p, first, b, third)) return false
            p = previousPlace[p]
        }
        return true
    }

    /** Removes corners whose triangle is as flat as one with its corner in the middle of the opposite side. */
    fun removeFlat(from: Int): Int {
        var start = mergeNear(from)
        var left = start
        if (start == NONE) start = from
        var v = next[start]
        while (v != start && next[v] != NONE) {
            if (isSame(v, next[v]) || isFlat(v)) {
                if (isSame(next[v], previous[v])) remove(next[v])
                v = previous[v]
                remove(next[v])
                left = v
                if (v == next[v]) break
                if (next[start] == NONE) start = previous[v]
                continue
            }
            v = next[v]
        }
        if (next[v] == NONE || next[v] == v || next[v] == previous[v]) return v
        if (isFlat(v)) {
            left = next[v]
            remove(v)
        }
        return left
    }

    private fun isFlat(v: Int): Boolean {
        val a = previous[v]
        val c = next[v]
        // Not quite zero, because of rounding.
        val flat = abs(area(x[a], y[a], (x[a] + x[c]) * HALF, (y[a] + y[c]) * HALF, x[c], y[c]))
        return abs(area(a, v, c)) <= flat * 4
    }

    private companion object {
        const val FIRST_ROOM = 16
        const val CELLS = 32767.0
        const val LEAST_TO_STRAIGHTEN = 8
        const val LONGEST_RUN = 256
        const val AREA_SHARE = 2e-4
        const val LARGEST_AREA_CHANGE = 2.5e8
        const val HALF = 0.5
    }
}
