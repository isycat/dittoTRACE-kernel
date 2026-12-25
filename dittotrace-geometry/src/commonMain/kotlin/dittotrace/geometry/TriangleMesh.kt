package dittotrace.geometry

import kotlin.math.abs

/**
 * Triangles that together cover a filled polygon. Corners [3·i], [3·i + 1] and [3·i + 2] are the numbers of the points of
 * triangle i, anticlockwise where y points up.
 */
class TriangleMesh internal constructor(
    val points: PointList,
    private val corners: IntArray,
    /** The outline of the polygon set that these triangles cover, or -1 where they cover several. */
    val sourceOutline: Int,
) {
    val size: Int get() = corners.size / TRIANGLE_CORNERS
    val indices: IntRange get() = 0 until size

    fun corner(triangle: Int, number: Int): Int = corners[TRIANGLE_CORNERS * triangle + number]

    operator fun get(triangle: Int): Triangle = Triangle(
        points[corners[TRIANGLE_CORNERS * triangle]],
        points[corners[TRIANGLE_CORNERS * triangle + 1]],
        points[
            corners[
                TRIANGLE_CORNERS *
                    triangle +
                    2,
            ],
        ],
    )

    val area: Double get() = indices.sumOf { this[it].area }

    fun moved(offset: Point): TriangleMesh =
        TriangleMesh(PointList(points.size).also { list -> points.forEach { list.add(it + offset) } }, corners, sourceOutline)

    internal fun withSource(outline: Int) = TriangleMesh(points, corners, outline)
}

internal const val TRIANGLE_CORNERS = 3

/** One filled triangle. */
data class Triangle(val a: Point, val b: Point, val c: Point) :
    Shape(),
    Sided {
    override val isClosed: Boolean get() = true
    override val segmentCount: Int get() = 3
    override val isSolid: Boolean get() = true
    override val box: Box get() =
        Box(minOf(a.x, b.x, c.x), minOf(a.y, b.y, c.y), maxOf(a.x, b.x, c.x), maxOf(a.y, b.y, c.y))

    val area: Double get() = abs((b.toReal() - a.toReal()).cross(c.toReal() - a.toReal())) / 2

    override fun segment(index: Int): Segment = when (index) {
        0 -> Segment(a, b)
        1 -> Segment(b, c)
        else -> Segment(c, a)
    }

    /** Whether [p] is inside or on a side. */
    operator fun contains(p: Point): Boolean {
        val first = orientation(a, b, p)
        val second = orientation(b, c, p)
        val third = orientation(c, a, p)
        if (first == 0 && second == 0 && third == 0) return (0..2).any { segment(it).squaredDistanceTo(p) == 0L }
        return (first >= 0 && second >= 0 && third >= 0) || (first <= 0 && second <= 0 && third <= 0)
    }

    override fun contains(p: Point, accuracy: Int): Boolean =
        p in this || (accuracy > 0 && (0..2).any { segment(it).squaredDistanceTo(p) <= accuracy.toLong() * accuracy })

    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean {
        if (p in this) {
            contact?.distance = 0
            contact?.at = p
            return true
        }
        return collidesSides(clearance, contact, { it.squaredDistanceTo(p) }, { it.nearestPoint(p) })
    }

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (segment.a in this) {
            contact?.distance = 0
            contact?.at = segment.a
            return true
        }
        return collidesSides(clearance, contact, { it.squaredDistanceTo(segment) }, { it.nearestPoint(segment) })
    }

    private inline fun collidesSides(
        clearance: Int,
        contact: Contact?,
        distance: (Segment) -> Long,
        nearest: (Segment) -> Point,
    ): Boolean {
        var least = Long.MAX_VALUE
        var best = 0
        for (i in 0..2) {
            val squared = distance(segment(i))
            if (squared < least) {
                least = squared
                best = i
            }
        }
        if (!isWithin(least, clearance)) return false
        contact?.distance = kotlin.math.sqrt(least.toDouble()).toInt()
        contact?.at = nearest(segment(best))
        return true
    }

    override fun moved(offset: Point): Triangle = Triangle(a + offset, b + offset, c + offset)
    override fun rotated(angle: Angle, center: Point): Triangle =
        Triangle(a.rotated(center, angle), b.rotated(center, angle), c.rotated(center, angle))

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) {
        target.addOutline(Polyline(PointList.of(listOf(a, b, c)), closed = true))
    }
}
