package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.sin
import dittotrace.testkit.assertClose
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TriangulationTest {
    private val square = squareAt(0, 0, 100)
    private val triangle = polylineOf(0 to 0, 100 to 0, 50 to 100, closed = true)

    private fun cut(vararg contours: Polyline): TriangleMesh =
        assertNotNull(Triangulator(0).triangulate(contours[0].points, contours.drop(1).map { it.points }))

    private fun TriangleMesh.triangles() = indices.map { this[it] }
    private fun PolygonSet.eachTriangle() = triangles.flatMap { it.triangles() }
    private fun PolygonSet.coveredArea() = triangles.sumOf { it.area }

    /** Triangles with three corners each, and, where [strict], an area each and every corner of the outline. */
    private fun assertSound(mesh: TriangleMesh, outline: Polyline, strict: Boolean = true) {
        assertTrue(mesh.size > 0)
        for (i in mesh.indices) {
            val corners = List(3) { mesh.corner(i, it) }
            assertEquals(3, corners.toSet().size, "$corners")
            assertTrue(corners.all { it in 0 until mesh.points.size })
            if (strict) assertTrue(mesh[i].area > 0)
        }
        if (strict) assertTrue(List(outline.size, outline::get).all { p -> (0 until mesh.points.size).any { mesh.points[it] == p } })
    }

    private fun roundish(corners: Int, radius: Int, center: Int = 0) = Polyline(closed = true).also { line ->
        repeat(corners) {
            val angle = 2.0 * PI * it / corners
            line.add(center + (radius * cos(angle)).toInt(), center + (radius * sin(angle)).toInt())
        }
    }

    @Test
    fun fractureEdgeIndexMatchesLinearScan() {
        val zones = kicadZones("vme-wren.kicad_polys")
        zones.forEach { it.unfracture() }
        assertTrue(zones.maxOf { zone -> zone.polygons.maxOf { it.holeCount } } >= 100)
        for (zone in zones) {
            val area = zone.area
            zone.fracture(simplifyFirst = false)
            assertFalse(zone.hasHoles())
            assertClose(area, zone.area, 1e-3)
        }
    }

    @Test
    fun basicTriangleTriangulation() {
        val mesh = cut(triangle)
        assertEquals(3, mesh.points.size)
        assertEquals(1, mesh.size)
        assertSound(mesh, triangle)
    }

    @Test
    fun basicSquareTriangulation() {
        val mesh = cut(square)
        assertEquals(4, mesh.points.size)
        assertEquals(2, mesh.size)
        assertSound(mesh, square)
    }

    @Test
    fun splitFirstFracturePartitionProducesMultipleLeaves() {
        val step = 20000
        val comb = Polyline(closed = true)
        comb.add(0, 0)
        for (tooth in 0 until 16) {
            val x = 2 * tooth * step
            comb.add(x + step, 0)
            comb.add(x + step, step * 3)
            comb.add(x + 2 * step, step * 3)
            comb.add(x + 2 * step, step * 4)
        }
        comb.add(0, step * 4)
        val parts = BalancedParts.of(comb, 4)
        assertEquals(4, parts.size)
        for (part in parts) assertTrue(part.area / comb.area > 0.15)
    }

    @Test
    fun earLookaheadImprovesBadTriangulationCase() {
        val triangles = kicadZones("bad_triangulation_case.kicad_polys").flatMap { it.eachTriangle() }
        val slim = triangles.count { triangle ->
            val sides = List(3) { triangle.segment(it) }.map { it.a.distanceTo(it.b) }
            sides.min() > 0 && sides.max() / sides.min() > 10
        }
        assertTrue(slim < 0.47 * triangles.size)
    }

    @Test
    fun concavePolygonTriangulation() {
        val outline = polylineOf(
            0 to 0,
            100000 to 0,
            100000 to 50000,
            50000 to 50000,
            50000 to 100000,
            0 to 100000,
            closed = true,
        )
        val mesh = cut(outline)
        assertSound(mesh, outline)
        assertEquals(4, mesh.size)
    }

    @Test
    fun degeneratePolygons() {
        for (outline in listOf(polylineOf(closed = true), polylineOf(0 to 0, closed = true), polylineOf(0 to 0, 100 to 0, closed = true))) {
            assertEquals(0, polygonsOf(outline).eachTriangle().size)
        }
    }

    @Test
    fun zeroAreaPolygon() {
        assertEquals(0.0, polygonsOf(polylineOf(0 to 0, 100 to 0, 50 to 0, 25 to 0, closed = true)).coveredArea())
    }

    @Test
    fun largePolygonStressTest() {
        val outline = roundish(1000, 10000)
        assertSound(cut(outline), outline, strict = false)
    }

    @Test
    fun selfIntersectingPolygon() {
        val bowtie = polygonsOf(polylineOf(0 to 0, 100 to 100, 100 to 0, 0 to 100, closed = true))
        assertEquals(5000.0, bowtie.coveredArea())
    }

    private val pinched = listOf(
        Point(165_000_000, 87_000_000),
        Point(179_000_000, 87_000_000),
        Point(174_000_000, 94_000_000),
        Point(169_000_000, 87_000_000),
        Point(167_000_000, 94_000_000),
    )

    @Test
    fun issue18083_SelfIntersectingPolygonArea() {
        val set = polygonsOf(polyline(pinched, closed = true))
        assertTrue(set.crossesItself())
        assertClose(49e12, set.coveredArea(), 1.0)
    }

    @Test
    fun issue18083_IndexedSelfTouchingOutlineArea() {
        val points = pinched.indices.flatMap { i ->
            val a = pinched[i]
            val b = pinched[(i + 1) % pinched.size]
            List(8) { Point(a.x + (b.x - a.x) * it / 8, a.y + (b.y - a.y) * it / 8) }
        }
        val set = polygonsOf(polyline(points, closed = true))
        assertClose(set.area, set.coveredArea(), 1.0)
    }

    @Test
    fun issue25141_FractureCorridorIsNotAPinchPoint() {
        val set = polygonsOf(
            polylineOf(
                0 to 0, 20000 to 0, 60001 to 40000, 60001 to 60000, 80000 to 50000, 60001 to 40000,
                20001 to 0, 100000 to 0, 100000 to 100000, 30000 to 20000, 90000 to 90000, 0 to 100000,
                closed = true,
            ),
        )
        val inHole = Point(64000, 50000)
        assertFalse(set.contains(inHole))
        assertTrue(set.eachTriangle().isNotEmpty())
        assertTrue(set.eachTriangle().none { it.collides(inHole) })
    }

    @Test
    fun nearlyCollinearVertices() {
        val outline = polylineOf(0 to 0, 1000000 to 0, 2000000 to 1, 3000000 to 0, 1500000 to 1000000, closed = true)
        assertSound(cut(outline), outline, strict = false)
    }

    @Test
    fun duplicateVertices() {
        val corners = listOf(Point(0, 0), Point(100, 0), Point(100, 100), Point(0, 100))
        val outline = polyline(corners.flatMap { listOf(it, it) }, closed = true)
        assertSound(cut(outline), outline, strict = false)
    }

    @Test
    fun extremeCoordinates() {
        val outline = squareAt(0, 0, 1_000_000_000)
        assertSound(cut(outline), outline, strict = false)
    }

    @Test
    fun errorRecoveryAndCleanup() {
        assertEquals(
            listOf(2, 0, 1),
            listOf(square, polylineOf(0 to 0, closed = true), triangle).map {
                polygonsOf(it).eachTriangle().size
            },
        )
    }

    @Test
    fun triangulatedPolygonInterface() {
        for (triangle in cut(square).triangles()) {
            for (p in listOf(triangle.a, triangle.b, triangle.c)) assertTrue(p in List(4, square::get))
            assertEquals(5000.0, triangle.area)
            assertTrue(triangle.isSolid)
        }
    }

    @Test
    fun sourceOutlineIndexTracking() {
        assertEquals(5, Triangulator(5).triangulate(triangle.points)?.sourceOutline)
        assertEquals(listOf(0, 1), polygonsOf(square, squareAt(500, 0, 100)).triangles.map { it.sourceOutline })
    }

    @Test
    fun parallelPartitionTriangulation() {
        val set = polygonsOf(roundish(120000, 4000000, center = 5000000))
        assertTrue(set.triangles.size > 1)
        assertClose(set.area, set.coveredArea(), 0.1)
    }

    @Test
    fun issue24059_HoleEliminationSentinelRemoval() {
        assertTrue(cut(squareAt(0, 0, 10000), polylineOf(0 to 0, 1000 to 1000, 0 to 2000, closed = true)).size > 0)
    }

    @Test
    fun issue24121_DegenerateHoleAllDuplicates() {
        assertTrue(cut(squareAt(0, 0, 10000), polyline(List(4) { Point(5000, 5000) }, closed = true)).size > 0)
    }

    @Test
    fun issue24121_DegenerateHoleBelowSimplification() {
        assertTrue(cut(squareAt(0, 0, 10000), squareAt(5000, 5000, 2)).size > 0)
    }

    @Test
    fun cacheTriangulation_AfterMove_FreshPoly() {
        assertEquals(1e8, polygonsOf(squareAt(0, 0, 10000)).moved(Point(1, 1)).coveredArea())
    }

    private fun meshOf(points: List<Point>, vararg corners: Int) = TriangleMesh(PointList.of(points), corners, 0)

    private fun TriangleMesh.leastAngle() = triangles().minOf { leastAngle(it.a, it.b, it.c) }
    private fun TriangleMesh.slivers() = triangles().count { isSliver(it.a, it.b, it.c) }
    private fun TriangleMesh.hasSide(a: Int, b: Int) = indices.any { i -> List(3) { corner(i, it) }.containsAll(listOf(a, b)) }

    @Test
    fun refineFlipsNonDelaunayDiagonal() {
        val mesh = meshOf(listOf(Point(0, 0), Point(10000, 0), Point(10000, 10000), Point(2000, 8000)), 0, 1, 2, 0, 2, 3)
        val better = refined(mesh)
        assertEquals(2, better.size)
        assertClose(mesh.area, better.area, 0.001)
        assertTrue(better.leastAngle() > mesh.leastAngle())
        for ((a, b) in listOf(0 to 1, 1 to 2, 2 to 3, 0 to 3, 1 to 3)) assertTrue(better.hasSide(a, b))
        assertFalse(better.hasSide(0, 2))
    }

    @Test
    fun refinePrefersFewerSliversOverDelaunay() {
        val points = listOf(Point(0, 0), Point(284000, 42000), Point(276000, 68000), Point(38000, 126000))
        val mesh = meshOf(points, 0, 1, 2, 0, 2, 3)
        assertTrue(isDelaunay(points[0], points[1], points[2], points[3]))
        assertEquals(1, mesh.slivers())
        val better = refined(mesh)
        assertEquals(2, better.size)
        assertClose(mesh.area, better.area, 0.001)
        assertEquals(0, better.slivers())
        assertFalse(better.hasSide(0, 2))
        assertTrue(better.hasSide(1, 3))
    }

    @Test
    fun refineLeavesDelaunayMeshUnchanged() {
        val same = refined(meshOf(List(4, squareAt(0, 0, 10000)::get), 0, 1, 2, 0, 2, 3))
        assertEquals(2, same.size)
        assertEquals(1e8, same.area)
        assertTrue(same.hasSide(0, 2))
    }

    @Test
    fun predicatesHandleFullCoordinateRange() {
        val a = Point(-2000000000, 0)
        val b = Point(2000000000, 0)
        val c = Point(2000000000, 1000)
        assertEquals(1, orientation(a, b, c))
        assertEquals(-1, orientation(a, c, b))
        assertTrue(isSliver(a, b, c))
    }

    @Test
    fun refinePreservesNonManifoldEdge() {
        val points = listOf(Point(0, 0), Point(100000, 0), Point(50000, 30000), Point(50000, -30000), Point(50000, 60000))
        val mesh = meshOf(points, 0, 1, 2, 0, 1, 3, 0, 1, 4)
        assertEquals(mesh.triangles(), refined(mesh).triangles())
    }

    /** A square with [steps] corners along each side. */
    private fun steppedSquare(steps: Int): Polyline {
        val corners = squareAt(0, 0, 1_000_000)
        return polyline(
            List(4) { corners.segment(it) }.flatMap { (a, b) ->
                List(steps) { Point(a.x + (b.x - a.x) * it / steps, a.y + (b.y - a.y) * it / steps) }
            },
            closed = true,
        )
    }

    @Test
    fun decimateRemovesCollinearRun() {
        val mesh = cut(steppedSquare(20))
        assertEquals(2, mesh.size)
        assertEquals(1e12, mesh.area)
    }

    @Test
    fun decimateKeepsVerticesBeyondBand() {
        val outline = polyline(
            List(21) { Point(it * 25000, if (it % 2 == 1) 100 else 0) } + Point(500000, -5000000) + Point(0, -5000000),
            closed = true,
        )
        assertEquals(outline.size - 2, cut(outline).size)
    }

    @Test
    fun decimateKeepsFractureBridges() {
        val set = polygonsOf(steppedSquare(25))
        set.addHole(squareAt(400000, 400000, 200000))
        val area = set.area
        set.fracture()
        assertClose(area, set.coveredArea(), 1e-6)
        assertTrue(set.eachTriangle().size < 20)
    }

    @Test
    fun benchmarkAllExtractedPolygons() {
        for (file in listOf("video", "issue8909", "issue21482", "issue3812").map { "$it.kicad_polys" }) {
            for (zone in kicadZones(file)) assertClose(zone.area, zone.coveredArea(), 0.1)
        }
    }
}
