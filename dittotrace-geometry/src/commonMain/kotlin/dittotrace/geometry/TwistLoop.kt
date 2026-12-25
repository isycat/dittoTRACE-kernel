package dittotrace.geometry

import dittotrace.maths.Int128
import dittotrace.maths.roundedToLong

/** A point nearer than this to an edge of the input may be on either side of the rounded result's boundary. */
internal const val NEAR = 0.7
internal const val ON_EDGE = Int.MIN_VALUE

/** The three corners of a loop and a point inside it, whose coordinates are doubled so that they can be halves. */
internal class TwistLoop(private val corners: Array<Point>) {
    private val turn = orientation(corners[0], corners[1], corners[2])
    private val insideX = doubledMean(corners[0].x, corners[1].x, corners[2].x)
    private val insideY = doubledMean(corners[0].y, corners[1].y, corners[2].y)
    private val left = minOf(corners[0].x, corners[1].x, corners[2].x) - 1L
    private val right = maxOf(corners[0].x, corners[1].x, corners[2].x) + 1L
    private val top = minOf(corners[0].y, corners[1].y, corners[2].y) - 1L
    private val bottom = maxOf(corners[0].y, corners[1].y, corners[2].y) + 1L

    /** How the loop winds about the point inside it: 0 where that point is on its edge. */
    val winding: Int

    init {
        var sum = 0
        for (i in corners.indices) {
            val part = windingOf(corners[i], corners[(i + 1) % TRIANGLE_CORNERS])
            sum = if (part == ON_EDGE || sum == ON_EDGE) ON_EDGE else sum + part
        }
        winding = if (sum == ON_EDGE) 0 else sum
    }

    private fun doubledMean(a: Int, b: Int, c: Int): Long =
        2L * a + (2.0 * ((b.toLong() - a + c.toLong() - a).toDouble()) / TRIANGLE_CORNERS).roundedToLong()

    /** What the edge adds to the winding about the point inside, or [ON_EDGE] where that point is on it. */
    fun windingOf(a: Point, b: Point): Int {
        val ax = 2L * a.x
        val ay = 2L * a.y
        val bx = 2L * b.x
        val by = 2L * b.y
        if ((ay <= insideY) == (by <= insideY)) {
            val isOn = ay == insideY && (ax == insideX || (by == insideY && (ax < insideX) != (bx < insideX)))
            return if (isOn) ON_EDGE else 0
        }
        val side = sideOfInside(a, b)
        if (side == 0) return ON_EDGE
        return if ((by > ay) == (side > 0)) side else 0
    }

    private fun sideOfInside(a: Point, b: Point): Int {
        val dx = 2 * (b.x.toLong() - a.x)
        val dy = 2 * (b.y.toLong() - a.y)
        return (Int128.ofProduct(dx, insideY - 2L * b.y) - Int128.ofProduct(dy, insideX - 2L * b.x)).sign
    }

    private fun isInside(p: Point) = (0..2).all { orientation(corners[it], corners[(it + 1) % TRIANGLE_CORNERS], p) == turn }

    /** Whether a point is inside the loop and [NEAR] or more from its sides. */
    fun isDeep(p: Point): Boolean {
        val isInBox = p.x > left && p.x < right && p.y > top && p.y < bottom
        return isInBox && isInside(p) &&
            (0..2).all { squaredLineDistance(p, corners[it], corners[(it + 1) % TRIANGLE_CORNERS]) >= NEAR * NEAR }
    }

    fun isNearBox(a: Point, b: Point): Boolean =
        maxOf(a.x, b.x) >= left && minOf(a.x, b.x) <= right && maxOf(a.y, b.y) >= top && minOf(a.y, b.y) <= bottom

    /** Whether the segment goes through the inside of the loop or along part of a side. */
    fun isEnteredBy(a: Point, b: Point): Boolean {
        if (a == b || !isNearBox(a, b)) return false
        var isAlongSide = false
        var below = 0
        var above = 0
        for (i in 0..2) {
            val sideA = orientation(corners[i], corners[(i + 1) % TRIANGLE_CORNERS], a)
            val sideB = orientation(corners[i], corners[(i + 1) % TRIANGLE_CORNERS], b)
            if (sideA == 0 && sideB == 0) {
                isAlongSide = true
            } else if (sideA != turn && sideB != turn) {
                return false
            }
            val side = orientation(a, b, corners[i])
            if (side < 0) below++
            if (side > 0) above++
        }
        return isAlongSide || (below > 0 && above > 0)
    }

    /** Whether the part of the loop that a-b cuts off, as seen from the point inside, is all near the edge from [s] to [t]. */
    fun cutsOffNear(a: Point, b: Point, s: Point, t: Point): Boolean {
        if (isInside(a) || isInside(b)) return false
        if (!isNear(a, s, t) || !isNear(b, s, t)) return false
        val side = sideOfInside(a, b)
        return corners.all { orientation(a, b, it) * side > 0 || isNear(it, s, t) }
    }

    private fun isNear(p: Point, s: Point, t: Point): Boolean {
        val dx = t.x.toDouble() - s.x
        val dy = t.y.toDouble() - s.y
        val px = p.x.toDouble() - s.x
        val py = p.y.toDouble() - s.y
        val along = if (dx == 0.0 && dy == 0.0) 0.0 else ((px * dx + py * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        val offX = px - along * dx
        val offY = py - along * dy
        return offX * offX + offY * offY < NEAR * NEAR
    }
}

/** A ring that a small triangle has to wait for. */
internal class Waiting(var ring: Ring? = null)

/** What goes around the point inside a loop: the input's paths, the ring that the loop is cut from, and all others. */
internal class Windings {
    val input = IntArray(2)
    var rest = 0
    var other = 0

    /** The edges of the input that are near the loop. */
    val near = mutableListOf<Segment>()
}
