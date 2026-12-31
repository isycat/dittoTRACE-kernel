package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline

/** Tells whether [point] is inside an outline that is given bit by bit. */
internal class InsideTest(private val point: Point) {
    private var first: Point? = null
    private var last = Point.ZERO
    private var isInside = false
    private var isOnEdge = false

    fun add(path: Polyline) {
        for (i in path.indices) {
            val corner = path[i]
            if (first == null) first = corner else pass(corner)
            last = corner
        }
    }

    /** Whether the point is inside, and not on the outline, once the outline is closed. */
    fun isInside(): Boolean {
        first?.let(::pass)
        return isInside && !isOnEdge
    }

    private fun pass(next: Point) {
        if (isOnEdge) return
        val isLevel = last.y == point.y && next.y == point.y
        if (next == point || (isLevel && (next.x > point.x) == (last.x < point.x))) {
            isOnEdge = true
        } else if ((last.y < point.y) != (next.y < point.y)) {
            val side = (last - point).cross(next - point)
            if (side == 0L) {
                isOnEdge = true
            } else if ((side > 0) == (next.y > last.y)) {
                isInside = !isInside
            }
        }
    }
}
