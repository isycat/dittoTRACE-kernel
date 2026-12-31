package dittotrace.geometry

import kotlin.math.abs

/** Whether sides of the polygon cross or touch, other than neighbours in their shared corner. */
fun PolygonSet.crossesItself(polygon: Int): Boolean {
    val contours = polygons[polygon].contours
    val sides = mutableListOf<Segment>()
    val places = mutableListOf<Pair<Int, Int>>()
    for ((c, line) in contours.withIndex()) {
        for (i in 0 until line.segmentCount) {
            sides.add(line.segment(i))
            places.add(c to i)
        }
    }
    val index = BoxIndex.of(sides.size) { i, put -> put(sides[i].a, sides[i].b) }
    for (i in sides.indices) {
        val (contour, number) = places[i]
        val last = contours[contour].segmentCount - 1
        val meets = index.any(Box.ofCorners(sides[i].a, sides[i].b)) { k ->
            val (otherContour, other) = places[k]
            val gap = abs(number - other)
            k > i && !(contour == otherContour && (gap == 1 || gap == last)) && sides[i].collides(sides[k], 0)
        }
        if (meets) return true
    }
    return false
}

fun PolygonSet.crossesItself(): Boolean = polygons.indices.any { crossesItself(it) }

fun PolygonSet.hasTouchingHoles(): Boolean = polygons.any { it.hasTouchingPoints() }
