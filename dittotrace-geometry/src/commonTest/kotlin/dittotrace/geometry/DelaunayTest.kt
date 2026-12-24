package dittotrace.geometry

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DelaunayTest {
    private fun edges(points: List<Point>): Set<Pair<Int, Int>> {
        val found = mutableListOf<Pair<Int, Int>>()
        forEachNeighbours(PointList.of(points)) { a, b -> found += minOf(a, b) to maxOf(a, b) }
        assertEquals(found.size, found.toSet().size)
        return found.toSet()
    }

    private fun randomPoints(random: Random, count: Int, reach: Int) =
        List(count) { Point(random.nextInt(-reach, reach), random.nextInt(-reach, reach)) }.distinct().sorted()

    /** Whether some circle through both points has none of the others inside. */
    private fun isNeighbour(points: List<Point>, a: Int, b: Int): Boolean {
        val others = points.indices.filter { it != a && it != b }
        val (left, right) = others.filter { orientation(points[a], points[b], points[it]) != 0 }
            .partition { orientation(points[a], points[b], points[it]) > 0 }
        val between = others.any {
            orientation(points[a], points[b], points[it]) == 0 && (points[it] - points[a]).dot(points[it] - points[b]) < 0
        }
        return !between && left.all { l -> right.all { r -> isDelaunay(points[a], points[b], points[l], points[r]) } }
    }

    @Test
    fun joinsWhatAnEmptyCircleJoins() {
        val random = Random(7)
        repeat(60) { round ->
            val points = randomPoints(random, 3 + round / 2, if (round % 2 == 0) 6 else 1_000_000_000)
            val edges = edges(points)
            for ((a, b) in edges) assertTrue(isNeighbour(points, a, b), "round $round: ${points[a]} ${points[b]}")
            assertEquals(points.size, 1 + JoinedSets(points.size).let { sets -> edges.count { (a, b) -> sets.join(a, b) } })
        }
    }

    @Test
    fun aTriangulationHasAllItsEdges() {
        val points = randomPoints(Random(3), 500, 1_000_000)
        val hull = convexHull(PointList.of(points)).size
        assertEquals(3 * points.size - 3 - hull, edges(points).size)
    }

    @Test
    fun pointsInLineAreJoinedInOrder() {
        assertEquals(setOf(0 to 1, 1 to 2, 2 to 3), edges(List(4) { Point(10 * it, -20 * it) }))
        assertEquals(setOf(0 to 1), edges(listOf(Point(0, 0), Point(0, 5))))
        assertEquals(emptySet(), edges(listOf(Point(0, 0))))
    }

    @Test
    fun aLineWithOnePointBesideIt() {
        for (y in listOf(-7, 7)) {
            val points = List(5) { Point(10 * it, 0) } + Point(50, y)
            assertEquals(setOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 1 to 5, 2 to 5, 3 to 5, 4 to 5), edges(points))
        }
    }
}
