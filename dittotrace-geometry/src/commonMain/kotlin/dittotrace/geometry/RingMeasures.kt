package dittotrace.geometry

/** The area of the ring from [start] on to [end], closed with a straight line. */
internal fun VertexRing.ringArea(start: Int, end: Int = start): Double {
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

internal fun VertexRing.crosses(a: Int, b: Int, c: Int, d: Int): Boolean {
    val first = sign(area(a, b, c))
    val second = sign(area(a, b, d))
    val third = sign(area(c, d, a))
    val fourth = sign(area(c, d, b))
    return (first != second && third != fourth) || (first == 0 && isBetween(a, c, b)) || (second == 0 && isBetween(a, d, b)) ||
        (third == 0 && isBetween(c, a, d)) || (fourth == 0 && isBetween(c, b, d))
}

private fun VertexRing.sign(value: Double) = when {
    value > 0 -> 1
    value < 0 -> -1
    else -> 0
}

private fun VertexRing.isBetween(a: Int, p: Int, b: Int) =
    x[p] <= maxOf(x[a], x[b]) && x[p] >= minOf(x[a], x[b]) && y[p] <= maxOf(y[a], y[b]) && y[p] >= minOf(y[a], y[b])

/**
 * The next corner on the way around the polygon. Where a hole was joined to the outline two corners share each end of the
 * bridge, and the way is then the one on this side of the bridge.
 */
internal fun VertexRing.outlineNext(v: Int): Int {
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

internal fun VertexRing.outlinePrevious(v: Int): Int {
    val p = previous[v]
    if (y[v] != y[p]) return p
    for (twin in intArrayOf(nextPlace[v], previousPlace[v])) if (twin != NONE && isSame(v, twin)) return previous[twin]
    return p
}

/** Whether the line from [a] towards [b] starts out inside the polygon. */
internal fun VertexRing.isLocallyInside(a: Int, b: Int): Boolean {
    val after = outlineNext(a)
    val before = outlinePrevious(a)
    return if (area(before, a, after) < 0) {
        area(a, b, after) >= 0 && area(a, before, b) >= 0
    } else {
        area(a, b, before) < 0 || area(a, after, b) < 0
    }
}

internal fun VertexRing.isMiddleInside(a: Int, b: Int): Boolean {
    val px = (x[a] + x[b]) / 2
    val py = (y[a] + y[b]) / 2
    var isInside = false
    forEach(a) { v ->
        val n = next[v]
        if ((y[v] > py) != (y[n] > py) && px < (x[n] - x[v]) * (py - y[v]) / (y[n] - y[v]) + x[v]) isInside = !isInside
    }
    return isInside
}

internal fun VertexRing.hasAtLeast(start: Int, count: Int): Boolean {
    var v = start
    repeat(count - 1) {
        v = next[v]
        if (v == start) return false
    }
    return true
}

internal fun Int.orElse(other: Int) = if (this == NONE) other else this
