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

fun polygonsOf(vararg outlines: Polyline): PolygonSet = PolygonSet().also { set -> outlines.forEach(set::addOutline) }

fun squareAt(x: Int, y: Int, size: Int): Polyline = polylineOf(x to y, x + size to y, x + size to y + size, x to y + size, closed = true)

fun PolygonSet.segments(): List<Segment> = polygons.flatMap { it.contours }.flatMap { line -> List(line.segmentCount, line::segment) }

/** Whether each arc is on neighbouring points only, starts and ends on points of the line, and has its points on it. */
fun Polyline.areArcsInPlace(): Boolean {
    if (isNotEmpty() && !isClosed && isSharedPoint(0)) return false
    val seen = mutableSetOf<Int>()
    var last = Polyline.NO_ARC
    for (i in 0 until size) {
        val arc = arcIndex(i)
        if (arc >= 0) {
            if (last != arc && arc in seen) return false
            if (!arcs[arc].collides(this[i], Arc.FINE_ERROR)) return false
            seen += arc
        }
        if (last != arc) {
            if (last >= 0 && arcs[last].end != this[if (isSharedPoint(i)) i else i - 1]) return false
            if (arc >= 0 && arcs[arc].start != this[i]) return false
        }
        last = arc
    }
    return when {
        last < 0 -> true
        isClosed && isSharedPoint(0) -> arcs[last].end == first()
        else -> arcs[last].end == last()
    }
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
