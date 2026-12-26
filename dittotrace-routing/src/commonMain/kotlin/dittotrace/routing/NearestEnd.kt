package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.last
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.slice
import dittotrace.geometry.splitAt

/** The path of [line] up to where it is nearest to [pointer] within the first [most] of it, or the longest part of it that is free. */
internal fun World.nearestEnd(line: Line, pointer: Point, most: Double): Polyline? {
    val path = line.path
    if (path.isEmpty()) return null
    val places = ArrayList<Point>()
    var last = path.last()
    var length = 0L
    for (i in 0 until path.segmentCount) {
        val side = path.segment(i)
        places += side.a
        val near = side.nearestPoint(pointer)
        if (near != side.a && near != side.b) places += near
        length += side.length
        if (length > most) {
            last = side.b
            break
        }
    }
    places += last
    val nearest = places.minBy { (it - pointer).length }
    freePart(line, nearest, 0)?.let { return it }
    var longest: Polyline? = null
    for (place in places) longest = freePart(line, place, longest?.length ?: 0) ?: longest
    return longest
}

private fun World.freePart(line: Line, end: Point, least: Long): Polyline? {
    val whole = line.path.copy()
    val at = whole.splitAt(end)
    if (at < 0) return null
    val part = whole.slice(0, at)
    return if (part.length < least || firstObstacle(line.like(part)) != null) null else part
}
