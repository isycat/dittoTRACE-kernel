package dittotrace.geometry

import dittotrace.maths.nearestEven
import kotlin.math.abs

internal fun ClipSweep.doCrossings(y: Int) {
    val isInOrder = isStillInOrder(y)
    level = y
    if (isInOrder) return
    findStretches()
    crossings = 0
    sortStretches(y)
    processCrossings()
}

/**
 * Whether no edge comes to lie before the one before it on the way up to [y]. For each edge it is known from where on
 * that can happen, so most are not looked at.
 */
private fun ClipSweep.isStillInOrder(y: Int): Boolean {
    val from = level
    // The table does not grow here, so its columns are looked up only once.
    val next = next
    val previous = previous
    val isTouched = isTouched
    val doubt = doubt
    val touched = touched
    val count = touched.size
    // An edge that changed may do so for the one after it too.
    for (i in 0 until count) {
        val after = next[touched[i]]
        if (after != NONE) touch(after)
    }
    var kept = 0
    var isInOrder = true
    val all = touched.size
    for (i in 0 until all) {
        val e = touched[i]
        isTouched[e] = false
        doubt[e] = ClipSweep.NO_LEVEL
        if (previous[e] == NONE) continue
        val at = firstDoubt(previous[e], e, from)
        if (at >= y) {
            touched[kept++] = e
        } else if (at != ClipSweep.NO_LEVEL) {
            doubt[e] = at
            checks.add(at, e)
        }
    }
    touched.truncate(kept)
    while (!checks.isEmpty() && checks.firstLevel() >= y) {
        val e = checks.firstEdge()
        // What was noted before the edge changed again counts no more.
        if (checks.firstLevel() == doubt[e]) {
            doubt[e] = ClipSweep.NO_LEVEL
            touched.add(e)
        }
        checks.removeFirst()
    }
    level = y
    for (i in 0 until touched.size) {
        val e = touched[i]
        isTouched[e] = true
        if (xNow(previous[e]) > xNow(e)) isInOrder = false
    }
    return isInOrder
}

/** The first level above [from] where [right] may come to lie before [left], or [NO_LEVEL] if it can not while both last. */
private fun ClipSweep.firstDoubt(left: Int, right: Int, from: Int): Int {
    val leftSlope = slope[left]
    val rightSlope = slope[right]
    val a = bottomOf(left)
    val b = bottomOf(right)
    if (leftSlope == 0.0 && rightSlope == 0.0 && a.x <= b.x) return ClipSweep.NO_LEVEL
    val lead = (a.x.toDouble() - b.x) + leftSlope * (from.toDouble() - a.y) - rightSlope * (from.toDouble() - b.y)
    val gain = rightSlope - leftSlope
    if (lead + gain > -ClipSweep.DOUBT) return from - 1
    val steps = (-ClipSweep.DOUBT - lead) / gain
    val end = maxOf(topOf(left).y, topOf(right).y)
    val areFar = gain <= 0 || steps >= from.toDouble() - end + 1
    // Rounded down, or one less where it is whole, which only has the edges looked at sooner.
    return if (areFar) ClipSweep.NO_LEVEL else (from - (steps - ClipSweep.HALF).nearestEven()).toInt()
}

/**
 * Notes the stretches of edges that are out of order at the top of the band. Those start at a touched edge, so the
 * others are only counted.
 */
private fun ClipSweep.findStretches() {
    stretchFrom.clear()
    stretchTo.clear()
    stretchLargest.clear()
    stretchFirst.clear()
    var largest = Int.MIN_VALUE
    var place = 0
    var e = firstEdge
    var left = touched.size
    var isBehind = false
    while (e != NONE && (left > 0 || isBehind)) {
        if (isTouched[e]) {
            left--
            if (!isBehind) largest = xNow(previous[e])
            isBehind = true
        }
        if (isBehind) {
            val here = xNow(e)
            isBehind = here < largest
            if (isBehind) addToStretch(e, place, largest)
        }
        e = next[e]
        place++
    }
}

/** Grows or starts the stretch that ends at [e] so that it holds each edge before it that is farther right. */
private fun ClipSweep.addToStretch(e: Int, place: Int, largest: Int) {
    var from = place
    var first = e
    while (true) {
        val base = if (stretchFrom.isEmpty()) 0 else stretchTo.last()
        while (from > base && xNow(previous[first]) > x[e]) {
            first = previous[first]
            from--
        }
        if (from > base || stretchFrom.isEmpty() || stretchLargest.last() <= x[e]) break
        from = stretchFrom.removeLast()
        first = stretchFirst.removeLast()
        stretchTo.removeLast()
        stretchLargest.removeLast()
    }
    stretchFrom.add(from)
    stretchTo.add(place + 1)
    stretchLargest.add(largest)
    stretchFirst.add(first)
}

/**
 * Merge sorts the stretches by x. Each pair that changes places is a crossing. The blocks are the same whatever the
 * stretches, so that crossings at one point always come in the same order.
 */
private fun ClipSweep.sortStretches(y: Int) {
    if (order.size < stretchTo.last()) order = IntArray(maxOf(stretchTo.last(), order.size * 2))
    for (s in 0 until stretchFrom.size) {
        var e = stretchFirst[s]
        for (place in stretchFrom[s] until stretchTo[s]) {
            order[place] = e
            e = next[e]
        }
    }
    var half = 1
    while (stretchFrom.isNotEmpty()) {
        val block = half * 2
        var kept = 0
        for (s in 0 until stretchFrom.size) {
            val from = stretchFrom[s]
            val to = stretchTo[s]
            var middle = from / block * block + half
            if (middle <= from) middle += block
            while (middle < to) {
                mergeOrder(maxOf(from, middle - half), middle, minOf(to, middle + half), y)
                middle += block
            }
            if (from / block != (to - 1) / block) {
                stretchFrom[kept] = from
                stretchTo[kept] = to
                kept++
            }
        }
        stretchFrom.truncate(kept)
        stretchTo.truncate(kept)
        half = block
    }
}

private fun ClipSweep.mergeOrder(from: Int, middle: Int, to: Int, y: Int) {
    if (x[order[middle - 1]] <= x[order[middle]]) return
    var left = from
    var right = middle
    while (left < right && right < to) {
        val e = order[right]
        if (x[e] < x[order[left]]) {
            for (i in right downTo left + 1) {
                addCrossing(order[i - 1], e, y)
                order[i] = order[i - 1]
            }
            order[left] = e
            right++
        }
        left++
    }
}

private fun ClipSweep.addCrossing(e1: Int, e2: Int, y: Int) {
    val lines = crossingPoint(bottomOf(e1), topOf(e1), bottomOf(e2), topOf(e2)) ?: Point(x[e1], y)
    val at = if (lines.y > bandBottom || lines.y < y) pulledIntoBand(lines, e1, e2, y) else lines
    if (crossings == crossingLeft.size) {
        crossingLeft = crossingLeft.copyOf(crossings * 2)
        crossingRight = crossingRight.copyOf(crossings * 2)
        crossingKey = crossingKey.copyOf(crossings * 2)
        crossingAt = crossingAt.copyOf(crossings * 2)
    }
    crossingLeft[crossings] = e1
    crossingRight[crossings] = e2
    crossingAt[crossings] = at.packed
    crossingKey[crossings++] = sweepKey(at)
}

/** Rounding can put a crossing just outside the band. */
private fun ClipSweep.pulledIntoBand(at: Point, e1: Int, e2: Int, y: Int): Point {
    val steep1 = abs(slope[e1])
    val steep2 = abs(slope[e2])
    if (steep1 > ClipSweep.FLAT || steep2 > ClipSweep.FLAT) {
        // Nearly level edges can meet far beyond the band, so the flatter one is followed only within it.
        val e = if (steep1 > steep2) e1 else e2
        val near = nearestOn(at, Point(xAt(e, bandBottom).toInt(), bandBottom), Point(xAt(e, y).toInt(), y))
        return Point(near.x, near.y.coerceIn(y, bandBottom))
    }
    val level = if (at.y < y) y else bandBottom
    return Point(xAt(if (steep1 < steep2) e1 else e2, level).toInt(), level)
}

private fun ClipSweep.nearestOn(p: Point, a: Point, b: Point): Point {
    if (a == b) return a
    val dx = b.x.toDouble() - a.x
    val dy = b.y.toDouble() - a.y
    val along = (((p.x.toDouble() - a.x) * dx + (p.y.toDouble() - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
    return Point(a.x + (along * dx).nearestEven().toInt(), a.y + (along * dy).nearestEven().toInt())
}

/** Does the crossings from the bottom up, each when its two edges are beside each other. */
private fun ClipSweep.processCrossings() {
    val turns = IntArray(crossings) { it }
    turns.sortByKeys(crossingKey)
    for (i in turns.indices) {
        if (!isAdjacent(turns[i])) {
            var k = i + 1
            while (!isAdjacent(turns[k])) k++
            turns[i] = turns[k].also { turns[k] = turns[i] }
        }
        val e1 = crossingLeft[turns[i]]
        val e2 = crossingRight[turns[i]]
        val at = Point(crossingAt[turns[i]])
        startCollecting()
        cross(e1, e2, at, 0)
        swap(e1, e2)
        joinLeft(e2, at, 0, isCrossing = true)
        joinRight(e1, at, 0, isCrossing = true)
        markCollected(e1, e2)
    }
}

private fun ClipSweep.isAdjacent(crossing: Int): Boolean {
    val e1 = crossingLeft[crossing]
    val e2 = crossingRight[crossing]
    return next[e1] == e2 || previous[e1] == e2
}
