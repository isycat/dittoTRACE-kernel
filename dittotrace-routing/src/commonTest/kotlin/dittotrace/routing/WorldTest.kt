package dittotrace.routing

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WorldTest {
    private val rules = MockRules()

    @Test
    fun layerRangesTurnRound() {
        val two = LayerRange.of(1, 0)
        assertEquals(0 to 1, two.start to two.end)
        assertTrue(0 in two && 1 in two)
        val four = LayerRange.of(1, 2)
        assertEquals(listOf(false, true, true, false), (0..3).map { it in four })
    }

    @Test
    fun holesCollide() {
        val first = via(0, 1_000_000, 1)
        val second = via(0, 2_000_000, 2)
        val world = worldOf(rules, first, second)
        assertEquals(0, world.findObstacles(first).size)

        rules.copper = 1_000_000
        world.findObstacles(first).single().let {
            assertSame(first, it.head)
            assertSame(second, it.item)
            assertEquals(1_000_000, it.clearance)
        }

        rules.copper = 200_000
        rules.holeToHole = 1_000_000
        world.findObstacles(first).single().let {
            assertSame<RoutedItem?>(first.hole, it.head)
            assertSame<RoutedItem?>(second.hole, it.item)
            assertEquals(1_000_000, it.clearance)
        }

        rules.holeToHole = 220_000
        rules.holeToCopper = 1_000_000
        val found = world.findObstacles(first)
        assertEquals(2, found.size)
        assertTrue(found.all { (it.head is Hole) != (it.item is Hole) && it.clearance == 1_000_000 })
    }

    @Test
    fun solidsWithoutShapeDoNotCollide() {
        val first = pad(0, 0, 1)
        val world = worldOf(rules, first, pad(100_000, 0, 2))
        assertTrue(world.findObstacles(first).isNotEmpty())
        val empty = Solid(Point.ZERO, null, FRONT, 2)
        assertTrue(!world.isInWay(first, empty, 0, ObstacleSearch.ALL, null))
    }

    @Test
    fun viasOfTwoNetsKeepClear() {
        rules.copper = 1_000_000
        assertTrue(obstaclesOf(via(0, 100_000, 2), via(0, 0, 1)).isNotEmpty())
    }

    @Test
    fun viasOfOneNetMayTouch() {
        rules.copper = 1_000_000
        assertEquals(0, obstaclesOf(via(0, 100_000, 1), via(0, 0, 1)).size)
    }

    @Test
    fun physicalRulesCountWithinANet() {
        rules.hasPhysicalRules = true
        rules.physical = 1_000_000
        assertEquals(1_000_000, obstaclesOf(via(0, 100_000, 1), via(0, 0, 1)).first().clearance)
    }

    @Test
    fun freePadsMayBeTouched() {
        rules.copper = 1_000_000
        assertEquals(0, obstaclesOf(via(0, 100_000, 2), pad(0, 0, 1, 250_000, isFree = true)).size)
    }

    @Test
    fun freePadsMayBeTouchedWherePhysicalRulesDoNotMatch() {
        rules.hasPhysicalRules = true
        rules.copper = 1_000_000
        assertEquals(0, obstaclesOf(via(0, 100_000, 2), pad(0, 0, 1, 250_000, isFree = true)).size)
    }

    @Test
    fun physicalRulesCountForFreePads() {
        rules.hasPhysicalRules = true
        rules.physical = 1_000_000
        assertTrue(obstaclesOf(via(0, 100_000, 2), pad(0, 0, 1, 250_000, isFree = true)).isNotEmpty())
    }

    @Test
    fun physicalHoleRulesCountWithinANet() {
        rules.hasPhysicalRules = true
        rules.physicalHole = 1_000_000
        assertTrue(obstaclesOf(via(0, 100_000, 1), pad(0, 0, 1, 250_000)).isNotEmpty())
    }

    @Test
    fun overlapWithinANetIsAllowedWherePhysicalRulesDoNotMatch() {
        rules.hasPhysicalRules = true
        assertEquals(0, obstaclesOf(via(0, 30_000, 1), via(0, 0, 1)).size)
    }

    @Test
    fun theLargerPhysicalRuleCounts() {
        rules.hasPhysicalRules = true
        rules.physical = 100_000
        rules.physicalHole = 2_000_000
        assertEquals(2_000_000, obstaclesOf(via(0, 100_000, 1), pad(0, 0, 1, 250_000)).maxOf { it.clearance })
    }

    private fun obstaclesOf(head: RoutedItem, other: RoutedItem) = worldOf(rules, other, head).findObstacles(head)

    @Test
    fun branchesKeepTheirChanges() {
        val first = track(Point.ZERO, Point(1_000_000, 0), 1)
        val second = track(Point(1_000_000, 0), Point(2_000_000, 0), 1)
        val world = worldOf(rules, first, second)
        val branch = world.branch()
        branch.remove(second)
        branch.add(line(1, 1_000_000, 0, 1_000_000, 1_000_000))
        assertEquals(listOf<RoutedItem>(first, second), world.all)
        assertEquals(2, world.joint(Point(1_000_000, 0), first)?.links?.size)
        assertEquals(Point(1_000_000, 1_000_000), branch.lineOf(first).path.last())
        assertTrue(branch.isGone(second))
        assertNull(branch.joint(Point(2_000_000, 0), 0, 1)?.links?.firstOrNull())

        world.commit(branch)
        assertEquals(2, world.all.size)
        assertEquals(Point(1_000_000, 1_000_000), world.lineOf(first).path.last())
        assertEquals(1, world.itemsOfNet(1).count { it !== first })
    }

    @Test
    fun splitPiecesStayAsTheyWere() {
        val whole = track(Point.ZERO, Point(10_000_000, 0), 1)
        whole.mark(Marks.LOCKED)
        val middle = Point(5_000_000, 0)
        for (half in listOf(whole.between(Point.ZERO, middle), whole.between(middle, Point(10_000_000, 0)))) {
            assertTrue(half.isLocked)
            assertEquals(whole.width, half.width)
        }
    }

    @Test
    fun arcsAreDraggedToAnotherRadius() {
        val line = quarter()
        val radius = line.path.arcs[0].radius
        line.dragArc(Point(950_000, 950_000), line.path.size / 2)
        assertEquals(1, line.path.arcs.size)
        assertNotEquals(radius, line.path.arcs[0].radius)
    }

    @Test
    fun arcsAreDraggedToACorner() {
        val line = quarter()
        line.dragArc(Point(999_950, 999_950), line.path.size / 2)
        assertEquals(0, line.path.arcs.size)
    }

    private fun quarter(): Line {
        val path = Polyline(width = 250_000)
        path.add(Arc.about(Point.ZERO, Point(1_000_000, 0), Angle(90.0), 250_000))
        return Line(path, 250_000, FRONT, 1)
    }

    @Test
    fun theNextAnchorIsNotOnTheTrackItself() {
        val target = track(Point(10_000_000, 10_000_000), Point(12_000_000, 10_000_000), 1)
        val world = worldOf(rules, target)
        val round = line(1, 0, 0, 2_000_000, 0, 2_000_000, 2_000_000, 0, 2_000_000, 0, 0)
        assertSame(target, world.nextAnchor(round)?.item)
    }

    @Test
    fun theNextAnchorIsNotBeforeAnArcOfTheTrack() {
        val target = track(Point(7_000_000, 0), Point(8_000_000, 0), 1)
        val track = line(1, 0, 0, 1_000_000, 0)
        track.path.add(Arc(Point(1_000_000, 0), Point(1_500_000, 500_000), Point(2_000_000, 0)))
        track.path.add(Point(3_000_000, 0))
        assertSame(target, worldOf(rules, target).nextAnchor(track)?.item)
    }
}
