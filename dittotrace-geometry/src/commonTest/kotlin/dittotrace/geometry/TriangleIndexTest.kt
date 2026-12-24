package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Collisions with a filled polygon set go through an index of its triangles, and must find what a look at each finds. */
class TriangleIndexTest {
    private val places = listOf(
        Point(0, 0),
        Point(999000, 0),
        Point(1001000, 0),
        Point(-400000, 0),
        Point(-250000, 0),
        Point(400000, 250000),
        Point(3000000, 3000000),
    )

    private fun roundish(center: Point, radius: Int, corners: Int) = polyline(
        List(corners) {
            val angle = 2.0 * PI * it / corners
            center + Point((radius * cos(angle)).rounded(), (radius * sin(angle)).rounded())
        },
        closed = true,
    )

    private fun blob() = polygonsOf(roundish(Point(0, 0), 1000000, 180)).also {
        it.addHole(roundish(Point(-400000, 0), 150000, 60))
        it.addHole(roundish(Point(400000, 250000), 120000, 60))
    }

    private fun PolygonSet.eachTriangle(): List<Triangle> = triangles.flatMap { mesh -> mesh.indices.map { mesh[it] } }

    /** The distance to [shape] where that collides, by looking at each triangle. */
    private fun PolygonSet.scanned(shape: Shape, clearance: Int): Int? = eachTriangle().mapNotNull { triangle ->
        Contact().takeIf { shape.collides(triangle, clearance, it) }?.distance
    }.minOrNull()

    private fun assertSameAsScan(set: PolygonSet, shape: Shape, clearance: Int = 0) {
        val contact = Contact()
        val found = if (set.collides(shape, clearance, contact)) contact.distance else null
        assertEquals(set.scanned(shape, clearance), found, "$shape")
        assertEquals(eachCollides(set, shape, clearance), set.collides(shape, clearance), "$shape")
    }

    private fun eachCollides(set: PolygonSet, shape: Shape, clearance: Int) = set.eachTriangle().any { shape.collides(it, clearance) }

    private fun squareOf(p: Point) = Rectangle(p, Point(1000, 1000))

    @Test
    fun firstColdCollideBuildsTheIndex() {
        val set = blob()
        assertTrue(set.collides(squareOf(Point(0, 0))))
        val mesh = set.currentMesh()
        assertTrue(mesh.meshes.isNotEmpty())
        assertTrue(set.collides(squareOf(Point(0, 0))))
        assertSame(mesh, set.currentMesh())
    }

    @Test
    fun triPointersSurviveMove() {
        val set = blob()
        val before = set.eachTriangle()
        assertTrue(before.size > 64)
        val offset = Point(123456, -654321)
        assertEquals(before.map { it.moved(offset) }, set.moved(offset).eachTriangle())
    }

    @Test
    fun compoundNearMissNotPruned() {
        val gap = 20000
        val a = Point(1000000 + gap, -100000)
        val b = Point(1000000 + gap, 100000)
        val compound = CompoundShape(listOf(ThickSegment(a, b, 0), ThickSegment(b, b + Point(50000, 0), 0)))
        assertSameAsScan(blob(), compound, gap / 2)
        assertSameAsScan(blob(), compound, gap * 4)
        assertTrue(blob().collides(compound, gap * 4))
    }

    @Test
    fun minDistanceMatchesFullScan() {
        val set = blob()
        for ((x, y, clearance) in listOf(
            Triple(1000000, 0, 0),
            Triple(1010000, 0, 10000),
            Triple(1010000, 0, 9999),
            Triple(1010000, 0, 10001),
            Triple(-400000, 0, 100000),
            Triple(0, 999000, 5000),
        )) {
            assertSameAsScan(set, Rectangle(x, y, 1, 1), clearance)
        }
    }

    @Test
    fun subThresholdPolygonMatchesFullScan() {
        val set = polygonsOf(roundish(Point(0, 0), 1000000, 8))
        assertTrue(set.eachTriangle().size < 32)
        for (p in listOf(Point(0, 0), Point(900000, 0), Point(1100000, 0), Point(0, 900000))) assertSameAsScan(set, squareOf(p))
    }

    @Test
    fun checkIndexDropped() {
        val set = blob()
        assertTrue(set.collides(squareOf(Point(0, 0))))
        val offset = Point(5000000, 0)
        val moved = set.moved(offset)
        for (p in places) {
            assertSameAsScan(moved, squareOf(p + offset))
            assertSameAsScan(moved, squareOf(p))
        }

        val old = set.currentMesh()
        set.addHole(roundish(Point(0, -500000), 100000, 60))
        assertNotSame(old, set.currentMesh())
        for (p in places + Point(0, -500000)) assertSameAsScan(set, squareOf(p))

        set.polygons.clear()
        assertTrue(set.triangles.isEmpty())
        set.addOutline(roundish(Point(8000000, 8000000), 900000, 180))
        assertTrue(set.triangles.isNotEmpty())
        for (p in listOf(Point(8000000, 8000000), Point(8890000, 8000000), Point(8910000, 8000000), Point(0, 0))) {
            assertSameAsScan(set, squareOf(p))
        }
    }
}
