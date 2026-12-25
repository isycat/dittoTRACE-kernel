package dittotrace.board.handles

import dittotrace.board.BoardShape
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FollowersTest {
    private val bench = Bench()
    private val moved = bench.line(at(0, 0), at(100, 0))

    private fun start(shape: BoardShape) = shape.ends(bench.handle(shape)).first()

    private fun end(shape: BoardShape) = shape.ends(bench.handle(shape)).last()

    private fun followers(ends: List<LineEnd> = listOf(start(moved))) = bench.board.followersOf(ends, ends.mapTo(HashSet()) { it.handle })

    private fun stretched(shape: BoardShape, isStart: Boolean = true) = Follower(
        if (isStart) start(shape) else end(shape),
        isWhole = false,
    )

    @Test
    fun endsAThousandthOfAMillimetreAwayFollow() {
        val exact = bench.line(at(0, 0), at(0, 100))
        val near = bench.line(Point(1000, 0), at(50, 100))
        bench.line(Point(1001, 1001), at(90, 90))
        assertEquals(listOf(stretched(exact), stretched(near)), followers())
    }

    @Test
    fun theDistanceIsMeasuredStraight() {
        bench.line(Point(1000, 1000), at(90, 90))
        assertTrue(followers().isEmpty())
    }

    @Test
    fun endsOnTheEdgeOfTheBoardJoinFromFurther() {
        val edge = bench.line(at(0, 0), at(100, 0), Layer.EDGE_CUTS)
        val next = bench.line(Point(7000, 7000), at(0, 100), Layer.EDGE_CUTS)
        bench.line(Point(-7000, 7300), at(0, 100), Layer.EDGE_CUTS)
        assertEquals(listOf(stretched(next)), followers(listOf(start(edge))))
    }

    @Test
    fun arcsComeAlongWhole() {
        val arc = bench.arc(at(0, 0), at(50, -50), at(100, 0))
        assertEquals(listOf(Follower(start(arc), isWhole = true)), followers())
    }

    @Test
    fun whatIsBehindAnArcFollowsIt() {
        val line = bench.line(at(-100, 0), at(0, 0))
        val arc = bench.arc(at(0, 0), Point(70_711, 29_289), at(100, 100))
        val next = bench.line(at(100, 100), at(100, 400))
        val found = bench.board.followersOf(listOf(end(line)), setOf(bench.handle(moved), bench.handle(line)))
        assertEquals(setOf(bench.handle(arc) to true, bench.handle(next) to false), found.mapTo(HashSet()) { it.end.handle to it.isWhole })
        assertEquals(at(100, 100), found.last().end.at)
    }

    @Test
    fun aClosedChainOfArcsComesOnce() {
        val line = bench.line(at(-100, 0), at(0, 0))
        val arcs = listOf(
            bench.arc(at(0, 0), Point(106_066, 43_934), at(150, 150)),
            bench.arc(at(150, 150), Point(106_066, 256_066), at(0, 300)),
            bench.arc(at(0, 300), Point(-106_066, 256_066), at(-150, 150)),
            bench.arc(at(-150, 150), Point(-106_066, 43_934), at(0, 0)),
        )
        val found = bench.board.followersOf(listOf(end(line)), setOf(bench.handle(moved), bench.handle(line)))
        assertEquals(arcs.map(bench::handle), found.map { it.end.handle }.sorted())
        assertTrue(found.all { it.isWhole })
    }

    @Test
    fun circlesAndOtherLayersDoNotFollow() {
        bench.shape(Figure.Circle(at(0, 0), at(50, 0)))
        bench.line(at(0, 0), at(0, 100), Layer.BACK_SILK)
        assertTrue(followers().isEmpty())
    }

    @Test
    fun endsThatAreNotTogetherAreNotGuessedAt() {
        bench.line(Point(-1000, 0), at(-50, 50))
        bench.line(Point(1000, 0), at(50, 50))
        assertTrue(followers().isEmpty())
    }

    @Test
    fun endsThatAreTogetherFollowTogether() {
        val lines = listOf(bench.line(at(0, 0), at(-50, 50)), bench.line(at(0, 0), at(50, 50)))
        assertEquals(lines.map { stretched(it) }, followers())
    }

    @Test
    fun whatMovesItselfDoesNotFollow() {
        val other = bench.line(at(0, 0), at(0, 100))
        assertTrue(followers(listOf(start(moved), start(other))).isEmpty())
        val neighbour = bench.line(at(0, 0), at(-50, -50))
        assertEquals(listOf(stretched(neighbour)), followers(listOf(start(moved), start(other))))
    }

    @Test
    fun bothEndsOfALineCanFollow() {
        val other = bench.line(at(0, 50), at(100, 50))
        val bridge = bench.line(at(0, 0), at(0, 50))
        assertEquals(listOf(stretched(bridge), stretched(bridge, isStart = false)), followers(listOf(start(moved), start(other))))
    }
}
