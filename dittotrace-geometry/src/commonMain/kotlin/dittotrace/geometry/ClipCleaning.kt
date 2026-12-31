package dittotrace.geometry

import kotlin.math.abs

/** Drops spikes, and points in line unless they are kept, and takes apart loops that rounding left. */
internal fun ClipRings.clean(dirty: Ring) {
    val ring = real(dirty) ?: return
    val isJudged = ring.isPending
    if (!isProper(ring.points) || (ring.isPending && !isTwistReal(ring))) {
        ring.giveUp()
        return
    }
    ring.isPending = false
    if (!dropNeedless(ring)) return
    splitSelfCrossings(ring)
    if (!isJudged && ring.points != NONE && isVerySmallTriangle(ring.points)) judgeSmallTriangle(ring)
}

/** Whether anything is left of the ring without its spikes and points in line; it is given up where not. */
private fun ClipRings.dropNeedless(ring: Ring): Boolean {
    var start = ring.points
    var op = start
    do {
        val isDropped = isNeedless(op)
        if (isDropped) {
            if (op == ring.points) ring.points = previous[op]
            op = unlink(op)
            start = op
            if (!isProper(op)) {
                ring.giveUp()
                return false
            }
        } else {
            op = next[op]
        }
    } while (isDropped || op != start)
    return true
}

private fun ClipRings.isNeedless(op: Int): Boolean {
    val a = point(previous[op])
    val b = point(op)
    val c = point(next[op])
    if (orientation(a, b, c) != 0) return false
    if (b == a || b == c || !keepInLine) return true
    val back = (b.x.toDouble() - a.x) * (c.x.toDouble() - b.x) + (b.y.toDouble() - a.y) * (c.y.toDouble() - b.y)
    return back < 0
}

/** A very small triangle stays only where the input shows that it is a region. It may have to wait for a twist around it. */
private fun ClipRings.judgeSmallTriangle(ring: Ring) {
    val around = Waiting()
    if (isTwistReal(ring, around)) return
    val twist = around.ring
    if (twist != null) {
        val later = addRing()
        later.owner = twist
        later.isPending = true
        later.points = ring.points
        setRing(later)
    }
    ring.giveUp()
}

private fun ClipRings.splitSelfCrossings(ring: Ring) {
    var op = ring.points
    while (op != NONE && !isTriangle(op)) {
        if (properlyCross(point(previous[op]), point(op), point(next[op]), point(next[next[op]]))) {
            if (op == ring.points || next[op] == ring.points) ring.points = previous[ring.points]
            split(ring, op)
            op = ring.points
        } else {
            op = next[op]
            if (op == ring.points) return
        }
    }
}

/** Splits off the loop between two crossing edges: the one before [op] and the one after the point after it. */
internal fun ClipRings.split(ring: Ring, op: Int) {
    val before = previous[op]
    val second = next[op]
    val after = next[second]
    ring.points = before
    val at = crossingPoint(point(before), point(op), point(second), point(after)) ?: Point.ZERO
    val crossingMark = marks?.at(mark[before], mark[op], mark[second], mark[after]) ?: 0
    val area = doubledArea(before)
    if (abs(area) < ClipRings.LEAST_DOUBLED_AREA) {
        ring.giveUp()
        return
    }
    val loopArea = doubledTriangleArea(at, point(op), point(second))
    ring.isSweepRing = false
    if (at == point(before) || at == point(after)) {
        previous[after] = before
        next[before] = after
    } else {
        val middle = addPoint(at, crossingMark, ring)
        previous[middle] = before
        next[middle] = after
        previous[after] = middle
        next[before] = middle
    }
    // A smaller loop that goes the other way is a twist: a hole or an island that rounding may have made up.
    val isTwist = abs(loopArea) <= abs(area / 2) && (loopArea > 0) != (area > 0)
    if (abs(loopArea) < 1) return
    val loop = addRing()
    loop.owner = if (isTwist) ring else ring.owner
    loop.isTwist = isTwist
    loop.isPending = isTwist
    ringOf[op] = loop.number
    ringOf[second] = loop.number
    val tip = addPoint(at, crossingMark, loop)
    previous[tip] = second
    next[tip] = op
    loop.points = tip
    previous[op] = tip
    next[second] = tip
    if (!isTree || isTwist) return
    val (outer, inner) = if (contains(tip, before)) loop to ring else ring to loop
    outer.splits = (outer.splits ?: mutableListOf()).also { it.add(inner) }
}

private fun ClipRings.doubledTriangleArea(a: Point, b: Point, c: Point): Double =
    (c.y.toDouble() + a.y) * (c.x.toDouble() - a.x) + (a.y.toDouble() + b.y) * (a.x.toDouble() - b.x) +
        (b.y.toDouble() + c.y) * (b.x.toDouble() - c.x)

/** Twice the area. */
private fun ClipRings.doubledArea(start: Int): Double {
    var sum = 0.0
    forEachPoint(start) {
        val a = point(previous[it])
        val b = point(it)
        sum += (a.y.toDouble() + b.y) * (a.x.toDouble() - b.x)
    }
    return sum
}

internal fun ClipRings.areReallyClose(a: Point, b: Point) = abs(a.x.toLong() - b.x) < 2 && abs(a.y.toLong() - b.y) < 2

internal fun ClipRings.isVerySmallTriangle(op: Int): Boolean {
    if (!isTriangle(op)) return false
    val a = point(previous[op])
    val b = point(op)
    val c = point(next[op])
    return areReallyClose(a, c) || areReallyClose(b, c) || areReallyClose(b, a)
}

private fun ClipRings.isTriangle(op: Int) = next[next[op]] == previous[op]

internal fun ClipRings.unlink(op: Int): Int {
    next[previous[op]] = next[op]
    previous[next[op]] = previous[op]
    return next[op]
}
