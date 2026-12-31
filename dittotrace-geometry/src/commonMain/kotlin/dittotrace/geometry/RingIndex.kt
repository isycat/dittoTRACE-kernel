package dittotrace.geometry

import kotlin.math.sqrt

/** Where a point is with respect to a ring. */
internal enum class Side { ON, INSIDE, OUTSIDE }

/**
 * The edges of a ring in horizontal stripes, so that finding which side of the ring a point is on looks at the edges of
 * one stripe only: about the square root of all of them.
 */
internal class RingIndex private constructor(
    private val ends: PointList,
    private val top: Int,
    private val stripeHeight: Long,
    private val starts: IntArray,
    private val edges: IntArray,
) {
    private val stripeCount get() = starts.size - 1

    private fun stripeOf(y: Int): Int = ((y.toLong() - top) / stripeHeight).coerceIn(0L, stripeCount - 1L).toInt()

    fun locate(p: Point): Side {
        if (p.y < top) return Side.OUTSIDE
        val stripe = stripeOf(p.y)
        var inside = false
        for (i in starts[stripe] until starts[stripe + 1]) {
            val a = ends[edges[i]]
            val b = ends[if (edges[i] + 1 == ends.size) 0 else edges[i] + 1]
            when (meeting(a, b, p)) {
                ON_SIDE -> return Side.ON
                CROSSED -> inside = !inside
            }
        }
        return if (inside) Side.INSIDE else Side.OUTSIDE
    }

    companion object {
        private const val MOST_STRIPES_PER_EDGE = 8
        private const val MOST_STRIPES = 65536

        /** An index of the closed ring through [ring], or null for one that is as fast to look through. */
        fun of(ring: PointList): RingIndex? {
            val box = ring.box
            if (ring.size < LEAST_TO_TIDY || box.height == 0L) return null
            val count = sqrt(ring.size.toDouble()).toInt().coerceIn(1, MOST_STRIPES)
            val height = (box.height + count - 1) / count
            fun stripe(y: Int) = ((y.toLong() - box.top) / height).coerceIn(0L, count - 1L).toInt()
            val starts = IntArray(count + 1)
            var total = 0L
            fun forEachStripe(edge: Int, action: (Int) -> Unit) {
                val a = ring[edge]
                val b = ring[if (edge + 1 == ring.size) 0 else edge + 1]
                if (a != b) for (s in stripe(minOf(a.y, b.y))..stripe(maxOf(a.y, b.y))) action(s)
            }
            for (edge in ring.indices) {
                forEachStripe(edge) {
                    starts[it + 1]++
                    total++
                }
            }
            if (total > ring.size.toLong() * MOST_STRIPES_PER_EDGE) return null
            for (s in 0 until count) starts[s + 1] += starts[s]
            val next = starts.copyOf(count)
            val edges = IntArray(total.toInt())
            for (edge in ring.indices) forEachStripe(edge) { edges[next[it]++] = edge }
            return RingIndex(ring, box.top, height, starts, edges)
        }
    }
}

/** Which side of a closed ring [p] is on, by looking at all of it. */
internal fun PointList.sideOf(p: Point): Side {
    if (size < LEAST_TO_TIDY) return Side.OUTSIDE
    var inside = false
    var a = last()
    for (i in 0 until size) {
        val b = this[i]
        when (meeting(a, b, p)) {
            ON_SIDE -> return Side.ON
            CROSSED -> inside = !inside
        }
        a = b
    }
    return if (inside) Side.INSIDE else Side.OUTSIDE
}

/** How a line from [p] to the right meets the edge from [a] to [b]. */
private fun meeting(a: Point, b: Point, p: Point): Int {
    val isAside = (a.y < p.y && b.y < p.y) || (a.y > p.y && b.y > p.y) || (a.x < p.x && b.x < p.x)
    if (isAside) return MISSED
    val turn = orientation(a, b, p)
    if (turn == 0 && p.x >= minOf(a.x, b.x)) return ON_SIDE
    // An edge counts at one of its two ends only, so a level edge never changes the answer.
    val isDown = b.y > p.y
    val isCrossed = (a.y > p.y) != isDown && (if (isDown) turn > 0 else turn < 0)
    return if (isCrossed) CROSSED else MISSED
}

private const val MISSED = 0
private const val CROSSED = 1
private const val ON_SIDE = 2
