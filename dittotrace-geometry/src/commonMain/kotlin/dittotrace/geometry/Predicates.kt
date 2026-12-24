package dittotrace.geometry

import dittotrace.maths.Int128
import kotlin.math.abs

/** Which way the turn a, b, c goes: 1 anticlockwise where y points up, -1 clockwise, 0 where they are in line. Exact. */
fun orientation(a: Point, b: Point, c: Point): Int {
    val abX = b.x.toLong() - a.x
    val abY = b.y.toLong() - a.y
    val acX = c.x.toLong() - a.x
    val acY = c.y.toLong() - a.y
    if (fitsLong(abX) && fitsLong(abY) && fitsLong(acX) && fitsLong(acY)) return (abX * acY - abY * acX).compareTo(0L)
    return wideCross(abX, abY, acX, acY).sign
}

/**
 * Whether [p] is outside or on the circle through the anticlockwise triangle a, b, c, so that the edge between them is
 * already the right one for a Delaunay triangulation. Exact but for points more than 1.5e9 units apart.
 */
fun isDelaunay(a: Point, b: Point, c: Point, p: Point): Boolean {
    val ax = a.x.toLong() - p.x
    val ay = a.y.toLong() - p.y
    val bx = b.x.toLong() - p.x
    val by = b.y.toLong() - p.y
    val cx = c.x.toLong() - p.x
    val cy = c.y.toLong() - p.y
    val aSquared = ax.toDouble() * ax + ay.toDouble() * ay
    val bSquared = bx.toDouble() * bx + by.toDouble() * by
    val cSquared = cx.toDouble() * cx + cy.toDouble() * cy
    val estimate =
        ax * (by * cSquared - bSquared * cy) - ay * (bx * cSquared - bSquared * cx) + aSquared * (bx.toDouble() * cy - by.toDouble() * cx)
    val sum = aSquared + bSquared + cSquared
    val margin = CIRCLE_MARGIN * sum * sum
    // Rounding cannot turn the sign of an estimate past the margin, so only near ties are worked out exactly.
    if (estimate > margin) return false
    if (estimate < -margin) return true
    if (abs(ax) > EXACT_REACH || abs(ay) > EXACT_REACH || abs(bx) > EXACT_REACH || abs(by) > EXACT_REACH ||
        abs(cx) > EXACT_REACH || abs(cy) > EXACT_REACH
    ) {
        return true
    }
    val aWide = Int128.of(ax * ax) + Int128.of(ay * ay)
    val bWide = Int128.of(bx * bx) + Int128.of(by * by)
    val cWide = Int128.of(cx * cx) + Int128.of(cy * cy)
    val exact = (cWide * by - bWide * cy) * ax - (cWide * bx - bWide * cx) * ay + aWide * wideCross(bx, by, cx, cy)
    return exact.sign <= 0
}

/** Whether a triangle's longest side is more than ten times its shortest. */
fun isSliver(a: Point, b: Point, c: Point): Boolean {
    val ab = squared(b.x.toDouble() - a.x, b.y.toDouble() - a.y)
    val bc = squared(c.x.toDouble() - b.x, c.y.toDouble() - b.y)
    val ca = squared(a.x.toDouble() - c.x, a.y.toDouble() - c.y)
    val shortest = minOf(ab, bc, ca)
    return shortest > 0.0 && maxOf(ab, bc, ca) > SLIVER_RATIO * shortest
}

private fun squared(x: Double, y: Double) = x * x + y * y

/** Products of two differences this small, and the difference of two such products, fit in 64 bits. */
private fun fitsLong(difference: Long) = difference in -PRODUCT_REACH..PRODUCT_REACH

private const val PRODUCT_REACH = 2147483647L

/** Past this distance the exact determinant could outgrow 128 bits. */
private const val EXACT_REACH = 1500000000L
private const val CIRCLE_MARGIN = 1e-13
private const val SLIVER_RATIO = 100.0
