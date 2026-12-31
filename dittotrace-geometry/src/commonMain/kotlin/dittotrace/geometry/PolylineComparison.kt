package dittotrace.geometry

import dittotrace.maths.atan2
import kotlin.math.abs

/** Whether the points are the same, arcs left out. */
fun Polyline.samePoints(other: Polyline): Boolean = points == other.points

/**
 * Whether the lines look the same once simplified, each point within [tolerance]. With [anyStart] a closed line may
 * start at another point or go the other way.
 */
fun Polyline.looksLike(other: Polyline, anyStart: Boolean = false, tolerance: Int = 0): Boolean {
    val mine = copy().also { it.simplify() }.points
    val its = other.copy().also { it.simplify() }.points
    if (mine.size != its.size) return false
    val a = if (anyStart) aroundMiddle(mine) else mine.toList()
    val b = if (anyStart) aroundMiddle(its) else its.toList()
    return a.indices.all { abs(a[it].x - b[it].x) <= tolerance && abs(a[it].y - b[it].y) <= tolerance }
}

private fun Polyline.aroundMiddle(points: PointList): List<Point> {
    var x = 0.0
    var y = 0.0
    points.forEach {
        x += it.x
        y += it.y
    }
    return points.toList().sortedBy { atan2(it.y - y / points.size, it.x - x / points.size) }
}
