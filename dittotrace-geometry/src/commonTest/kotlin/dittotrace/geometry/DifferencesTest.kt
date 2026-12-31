package dittotrace.geometry

import dittotrace.testkit.assertClose
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Where the kernel gives another answer than KiCad on purpose: see `parity/differences.tsv`. */
class DifferencesTest {
    @Test
    fun clippedRingsNeverRepeatTheirFirstPoint() {
        val set = polygonsOf(squareAt(0, 0, 1000))
        set.addArc(Arc(Point(0, 0), Point(500, 500), Point(1000, 0), 200), 5, ErrorSide.INSIDE)
        set.simplify()
        set.forEachContour { assertNotEquals(it.first(), it.last()) }
    }

    @Test
    fun trianglesOfTinyTangledOutlinesCoverTheirArea() {
        val set = polygonsOf(polylineOf(0 to 0, 300 to 200, 300 to 0, 0 to 200, 150 to 300, 100 to 0, closed = true))
        val covered = set.triangles.sumOf { it.area }
        set.simplify()
        assertClose(set.area, covered, 3.0)
    }

    @Test
    fun strayHolesAreKept() {
        val hole = squareAt(5000, 5000, 100)
        val set = polygonsOf(squareAt(0, 0, 1000))
        set.addHole(hole)
        set.sortContours()
        assertTrue(set.polygons.flatMap { it.contours }.any { it.box == hole.box })
    }

    @Test
    fun hatchLinesOfALengthKeepEverySlope() {
        val lines = polygonsOf(squareAt(0, 0, 10000)).hatchLines(listOf(1.0, -1.0), 1000, 500)
        val slopes = lines.map { (it.b.y - it.a.y).toDouble() / (it.b.x - it.a.x) }
        assertTrue(slopes.any { it > 0 } && slopes.any { it < 0 })
    }

    @Test
    fun roundedRectanglesAreAdded() {
        val set = polygonsOf(squareAt(5000, 5000, 100))
        Rectangle(Point(0, 0), Point(1000, 1000), cornerRadius = 100).addTo(set, 5, ErrorSide.INSIDE)
        assertEquals(2, set.outlineCount)
    }

    @Test
    fun distancesToRoundedCornersAreThoseOfTheArc() {
        val radius = 1_000_000
        val rectangle = Rectangle(Point(0, 0), Point(4 * radius, 4 * radius), radius)
        val contact = Contact()
        assertTrue(rectangle.collides(Disc(Point(-radius, -radius), 0), 3 * radius, contact))
        val toCorner = Point(radius, radius).distanceTo(Point(-radius, -radius)) - radius
        assertTrue(abs(contact.distance - toCorner) <= 1, "${contact.distance}")
    }

    private fun arcLine(x: Int, down: Int) = Polyline().also {
        it.add(Arc(Point(x, down), Point(x + 500_000, down - 500_000), Point(x + 1_000_000, down)))
    }

    @Test
    fun linesWithArcsGiveTheirClosestContact() {
        val far = arcLine(0, 0)
        far.add(Arc(Point(1_000_000, 0), Point(1_500_000, -700_000), Point(2_000_000, 0)))
        val contact = Contact()
        assertTrue(far.collides(arcLine(500_000, -500_000) as Shape, 2_000_000, contact))
        assertEquals(far.arcs.minOf { it.clearanceTo(arcLine(500_000, -500_000)) }, contact.distance)
    }

    @Test
    fun nearestPointsOfArcsAreTheNearestOfAllCandidates() {
        val first = Arc(Point(0, 0), Point(5_000, 5_000), Point(10_000, 0))
        val second = Arc(Point(15_000, 0), Point(20_000, 5_000), Point(25_000, 0))
        val pair = assertNotNull(first.nearestPoints(second as Shape))
        assertEquals(Point(10_000, 0) to Point(15_000, 0), pair.first to pair.second)
    }

    @Test
    fun nearestPointsOfPolygonSetsKnowHoles() {
        val holed = polygonsOf(squareAt(0, 0, 1000)).also { it.addHole(squareAt(100, 100, 800)) }
        val pair = assertNotNull(polygonsOf(squareAt(450, 450, 100)).nearestPoints(holed))
        assertEquals(350L * 350, pair.squaredDistance)
    }

    @Test
    fun pointsInHolesAreOutside() {
        val holed = polygonsOf(squareAt(0, 0, 1000)).also { it.addHole(squareAt(100, 100, 800)) }
        assertFalse(holed.contains(Point(500, 500)))
        assertTrue(holed.isInOutline(Point(500, 500)))
    }

    @Test
    fun askingForThePlaceDoesNotChangeTheAnswer() {
        val segment = ThickSegment(Point(0, 0), Point(1000, 0), 100)
        for (x in 1000..1300) {
            for (clearance in listOf(0, 100, 150)) {
                val disc = Disc(Point(x, x - 900), 50)
                assertEquals(segment.collides(disc, clearance), segment.collides(disc, clearance, Contact()), "$x $clearance")
            }
        }
    }

    @Test
    fun middleOfASweptArcIsOnItsRoundedCircle() {
        val start = Point(0, 0)
        val end = Point(1001, 0)
        val arc = Arc.ofSweep(start, end, Angle(180.0))
        assertEquals(start.rotated(Point(501, 0), Angle(-90.0)), arc.mid)
    }

    @Test
    fun theDistanceOfTwoArcsIsThatOfTheirCircles() {
        val center = Point(0, 0)
        val inner = Arc.about(center, Point(5_000_000, 0), Angle(90.0), 200_000)
        val outer = Arc.about(center, Point(6_000_000, 0), Angle(80.0), 100_000)
        val contact = Contact()
        assertTrue(inner.collides(outer, 1_000_000, contact))
        assertTrue(abs(contact.distance - 850_000) <= 1, "${contact.distance}")
    }
}
