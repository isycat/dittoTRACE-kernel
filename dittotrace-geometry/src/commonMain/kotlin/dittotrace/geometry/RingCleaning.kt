package dittotrace.geometry

import kotlin.math.abs

private const val LEAST_TO_STRAIGHTEN = 8
private const val LONGEST_RUN = 256
private const val AREA_SHARE = 2e-4
private const val LARGEST_AREA_CHANGE = 2.5e8

/** Removes corners that repeat the one before them, from [start] to [end], and returns the end. */
internal fun VertexRing.dropRepeats(start: Int, end: Int): Int {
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
internal fun VertexRing.removeSpikes(start: Int): Int {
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
internal fun VertexRing.mergeNear(start: Int): Int {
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
internal fun VertexRing.straighten(from: Int): Int {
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

private fun VertexRing.isBeside(p: Int, a: Int, b: Int): Boolean {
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
private fun VertexRing.isEmptyTriangle(a: Int, b: Int, c: Int): Boolean {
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
internal fun VertexRing.removeFlat(from: Int): Int {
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

private fun VertexRing.isFlat(v: Int): Boolean {
    val a = previous[v]
    val c = next[v]
    // Not quite zero, because of rounding.
    val flat = abs(area(x[a], y[a], (x[a] + x[c]) * HALF, (y[a] + y[c]) * HALF, x[c], y[c]))
    return abs(area(a, v, c)) <= flat * 4
}
