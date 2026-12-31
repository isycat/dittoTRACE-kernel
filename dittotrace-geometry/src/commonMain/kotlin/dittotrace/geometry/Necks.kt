package dittotrace.geometry

import kotlin.math.abs

/**
 * The places where the area inside this closed line is narrower than [width], each as the two corners that are so near to each
 * other. Holes have to be joined to the line. What sticks out less than [width] on one side of a place does not count.
 */
fun Polyline.necks(width: Int): List<Segment> {
    if (width <= 0 || size < FEWEST_CORNERS) return emptyList()
    val ring = VertexRing()
    ring.box = box
    var last = NONE
    val isTurned = isClockwise()
    for (i in 0 until size) {
        val number = if (isTurned) size - 1 - i else i
        val p = this[number]
        if (last == NONE || p.x.toDouble() != ring.x[last] || p.y.toDouble() != ring.y[last]) last = ring.add(p, number, last)
    }
    var first = ring.next[last]
    if (first != last && ring.isSame(last, first)) {
        ring.remove(first)
        first = last
    }
    ring.updateOrder(first)
    return NeckFinder(ring, first, width).find().map { (a, b) -> Segment(this[a], this[b]) }
}

private const val FEWEST_CORNERS = 4

private fun Polyline.isClockwise(): Boolean {
    var sum = 0.0
    for (i in 0 until size) {
        val p = this[i]
        val q = this[if (i + 1 == size) 0 else i + 1]
        sum += (q.x.toDouble() - p.x) * (q.y.toDouble() + p.y)
    }
    return sum > 0
}

private class NeckFinder(private val ring: VertexRing, private val first: Int, private val width: Int) {
    fun find(): List<Pair<Int, Int>> {
        val necks = LinkedHashSet<Pair<Int, Int>>()
        val seen = HashSet<Int>()
        var v = ring.next[first]
        while (v != first) {
            val match = if (v in seen) NONE else match(v)
            if (match != NONE && match !in seen && necks.add(ring.number[v] to ring.number[match])) {
                for (end in intArrayOf(v, match)) {
                    seen.add(end)
                    seen.add(ring.next[end])
                    seen.add(ring.previous[end])
                }
            }
            v = ring.next[v]
        }
        return necks.sortedWith(compareBy({ it.first }, { it.second }))
    }

    /** The nearest corner over the area from [v], where there is one within the width. */
    private fun match(v: Int): Int {
        if (ring.isLocallyInside(ring.previous[v], ring.next[v])) return NONE
        val limit = width.toDouble() * width
        var least = Double.MAX_VALUE
        var match = NONE
        ring.forEachNear(v, width) { p ->
            val distance = ring.squaredDistance(v, p)
            val isNear = distance < limit && distance < least && distance > 0 && abs(ring.number[p] - ring.number[v]) > 1
            val isNeck = isNear && ring.isLocallyInside(p, v) && isSubstantial(p, v) && isSubstantial(v, p)
            if (isNeck) {
                least = distance
                match = p
            }
        }
        return match
    }

    /** Whether the outline goes further than the width both ways on both sides between [a] and [b]. */
    private fun isSubstantial(a: Int, b: Int): Boolean = goesFar(a, b, ring::outlineNext) && goesFar(a, b, ring::outlinePrevious)

    private inline fun goesFar(a: Int, b: Int, step: (Int) -> Int): Boolean {
        var isWide = false
        var isTall = false
        var p = step(a)
        var steps = 0
        var isFar = false
        while (!isFar && !ring.isSame(p, b) && !ring.isSame(p, a)) {
            if (++steps > ring.size) return false
            isWide = isWide || abs(ring.x[p] - ring.x[a]) > width
            isTall = isTall || abs(ring.y[p] - ring.y[a]) > width
            isFar = isWide && isTall
            p = step(p)
        }
        return ring.isSame(p, a) || isFar
    }
}
