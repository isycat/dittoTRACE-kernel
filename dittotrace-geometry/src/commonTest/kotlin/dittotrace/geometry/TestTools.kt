package dittotrace.geometry

import dittotrace.testkit.kicadText
import kotlin.math.abs
import kotlin.test.assertTrue

fun assertNear(expected: Point, actual: Point, tolerance: Int) =
    assertTrue(abs(expected.x - actual.x) <= tolerance && abs(expected.y - actual.y) <= tolerance, "expected $expected, but got $actual")

/** Whether two sides have the same ends, whichever way round. */
fun haveSameEnds(first: Segment, second: Segment): Boolean = first == second || first == second.reversed

fun polylineOf(vararg points: Pair<Int, Int>, closed: Boolean = false): Polyline =
    Polyline(PointList.of(points.map { (x, y) -> Point(x, y) }), closed)

/** A line through points given by their coordinates, x and y in turn. */
fun polylineOf(coordinates: IntArray): Polyline = Polyline(PointList.of(coordinates.toList().chunked(2) { (x, y) -> Point(x, y) }))

fun polygonsOf(vararg outlines: Polyline): PolygonSet = PolygonSet().also { set -> outlines.forEach(set::addOutline) }

fun squareAt(x: Int, y: Int, size: Int): Polyline = polylineOf(x to y, x + size to y, x + size to y + size, x to y + size, closed = true)

fun PolygonSet.segments(): List<Segment> = polygons.flatMap { it.contours }.flatMap { line -> List(line.segmentCount, line::segment) }

/** Whether each arc is on neighbouring points only, starts and ends on points of the line, and has its points on it. */
fun Polyline.areArcsInPlace(): Boolean {
    if (isNotEmpty() && !isClosed && isSharedPoint(0)) return false
    val order = indices.map { arcIndex(it) }.filterIndexed { i, arc -> i == 0 || arc != arcIndex(i - 1) }.filter { it >= 0 }
    val last = if (isEmpty()) Polyline.NO_ARC else arcIndex(lastIndex)
    val end = if (isClosed && isSharedPoint(0)) first() else points.toList().lastOrNull()
    return order.distinct().size == order.size && indices.all { isArcInPlace(it) } && (last < 0 || arcs[last].end == end)
}

/** Whether a point is on its arc, and is an end of the arcs that start or end there. */
private fun Polyline.isArcInPlace(i: Int): Boolean {
    val arc = arcIndex(i)
    val before = if (i == 0) Polyline.NO_ARC else arcIndex(i - 1)
    val isOnArc = arc < 0 || arcs[arc].collides(this[i], Arc.FINE_ERROR)
    if (arc == before) return isOnArc
    val endsBefore = before < 0 || arcs[before].end == this[if (isSharedPoint(i)) i else i - 1]
    return isOnArc && endsBefore && (arc < 0 || arcs[arc].start == this[i])
}

fun PolygonSet.areArcsInPlace(): Boolean = polygons.all { polygon -> polygon.contours.all { it.areArcsInPlace() } }

/** The smallest angle of a triangle in degrees. */
fun leastAngle(a: Point, b: Point, c: Point): Double {
    fun at(corner: Point, p: Point, q: Point) = abs((Angle.of(p - corner) - Angle.of(q - corner)).normalized180().degrees)
    return minOf(at(a, b, c), at(b, c, a), at(c, a, b))
}

fun polyline(points: List<Point>, closed: Boolean = false): Polyline = Polyline(PointList.of(points), closed)

/** The polygons that KiCad dumped for zone number [zone] of a file. Pieces of them are cut by the caller. */
fun kicadZone(file: String, zone: Int): PolygonSet = kicadZones(file)[zone]

fun kicadZones(file: String): List<PolygonSet> = kicadText("qa/data/triangulation/$file").split("(zone (layer ").drop(1).map { text ->
    polygonsFrom(text.substringAfter("polyset ").splitToSequence(' ', '\n').filter { it.isNotEmpty() }.iterator())
}

/** Reads the words that KiCad writes for a polygon set, from the number of polygons on. */
fun polygonsFrom(words: Iterator<String>): PolygonSet {
    fun number() = words.next().toInt()
    return PolygonSet(
        MutableList(number()) {
            check(words.next() == "poly")
            Polygon(MutableList(number()) { Polyline(PointList.of(List(number()) { Point(number(), number()) }), closed = true) })
        },
    )
}
