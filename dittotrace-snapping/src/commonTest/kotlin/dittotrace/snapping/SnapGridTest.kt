package dittotrace.snapping

import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.toReal
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnapGridTest {
    private val grid = EvenGrid(Point(100, 100))
    private val range = SnapRange(1.0, 100, 0)

    private fun check(grid: SnapGrid, vararg cases: Pair<Point, Point>) = cases.forEach { (from, to) ->
        assertEquals(to, grid.nearest(from), "$from")
    }

    @Test
    fun theNearestPointOfTheGridIsTaken() {
        check(grid, Point(149, 251) to Point(100, 300), Point(200, 300) to Point(200, 300), Point(-149, -251) to Point(-100, -300))
        check(EvenGrid(Point(50, 50)), Point(26, 74) to Point(50, 50))
        check(EvenGrid(Point(25, 25)), Point(26, 74) to Point(25, 75))
        check(EvenGrid(Point(1000, 1000)), Point(1234, 5678) to Point(1000, 6000))
    }

    @Test
    fun theGridGoesThroughItsOrigin() = check(EvenGrid(Point(100, 100), Point(25, 25)), Point(149, 251) to Point(125, 225))

    @Test
    fun theStepsNeedNotBeEven() = check(EvenGrid(Point(25, 75)), Point(30, 100) to Point(25, 75), Point(40, 120) to Point(50, 150))

    @Test
    fun theLinesOfTheAxesCountAsLinesOfTheGrid() =
        check(grid.copy(axes = Point(75, 75)), Point(80, 80) to Point(75, 75), Point(95, 95) to Point(100, 100))

    @Test
    fun aSegmentIsMetWhereTheGridCrossesIt() {
        fun check(expected: Point, p: Point, a: Point, b: Point, step: Int = 100) =
            assertEquals(expected, EvenGrid(Point(step, step)).nearestOn(Segment(a, b), p))
        check(Point(200, 0), Point(150, 50), Point.ZERO, Point(300, 0))
        check(Point(200, 200), Point(150, 150), Point(200, 0), Point(200, 400))
        check(Point(250, 250), Point(150, 250), Point.ZERO, Point(400, 400))
        check(Point(100, 0), Point(50, 100_000), Point.ZERO, Point(200, 0))
        check(Point(50, 25), Point(48, 27), Point(0, 25), Point(100, 25), step = 50)
        check(Point(500, 1000), Point(400, 800), Point(500, 0), Point(500, 2000), step = 1000)
        check(Point(100, 100), Point(95, 95), Point(100, 100), Point(100, 100))
    }

    @Test
    fun theEndsOfASegmentAreTakenWhereTheyAreNearer() {
        val segment = Segment(Point(50, 50), Point(150, 50))
        assertEquals(Point(50, 50), grid.nearestOn(segment, Point(55, 55)))
        assertEquals(Point(150, 50), grid.nearestOn(segment, Point(145, 55)))
    }

    @Test
    fun anArcIsMetWhereTheGridCrossesIt() {
        val arc = Arc(Point(50, 0), Point(50, 50), Point(0, 50), 0)
        assertEquals(Point(50, 50), EvenGrid(Point(50, 50)).nearestOn(arc, Point(25, 25)))
        val quarter = Arc.ofCenter(Point(1000, 0), Point(0, 1000), Point.ZERO)
        val met = grid.nearestOn(quarter, Point(640, 730))
        assertEquals(1000.0, met.toReal().length, 1.0)
        assertTrue(met.distanceTo(Point(600, 700)) < 100, "$met")
    }

    @Test
    fun raysCrossTheGridBesideThePlaceOfThePointOnThem() {
        val angles = SnapAngles(Point.ZERO, 45.0)
        fun snapped(at: Point, grid: SnapGrid?) = SnapResolver().resolve(
            at,
            angles.candidates(at, range, grid) + grid?.candidates(at, range).orEmpty(),
        )
        assertEquals(Point(500, 500), snapped(Point(700, 300), grid).at)
        assertEquals(Point(510, 510), snapped(Point(700, 320), null).at)
        assertEquals(Point(700, 0), snapped(Point(690, 20), grid).at)
        assertEquals(emptyList<SnapCandidate>(), angles.candidates(Point.ZERO, range))
    }

    @Test
    fun theRangeKeepsWithinTheGridThatIsSeen() {
        val wide = SnapRange.of(10.0)
        assertEquals(listOf(250, 200, 300), listOf(wide.near, wide.catch, wide.release))
        val narrow = SnapRange.of(10.0, visibleStep = 100)
        assertEquals(listOf(100, 50, 150), listOf(narrow.near, narrow.catch, narrow.release))
        assertEquals(250.0, narrow.scale)
    }

    @Test
    fun linesGoOnFromWhatWasSnappedTo() {
        val lines = SnapLines(Point(100, 100))
        assertEquals(lines, lines.after(Point(100, 700)))
        assertEquals(Point(150, 700), lines.after(Point(150, 700)).origin)
        val near = lines.candidates(Point(500, 199), range).single()
        assertEquals(SnapPlace.Along(Point(100, 100), Point(1, 0).toReal()), near.place)
        assertEquals(emptyList<SnapCandidate>(), lines.candidates(Point(500, 220), SnapRange(1.0, 100, 30)))
        assertEquals(listOf(near.id), lines.candidates(Point(500, 220), SnapRange(1.0, 100, 30), setOf(near.id)).map { it.id })
    }

    @Test
    fun theRestOfAnEditedItemIsSnappedTo() {
        val own = OwnShape(Uuid(1, 1), Point(0, 90), listOf(Point(50, 0), Point(500, 0)), listOf(Segment(Point.ZERO, Point(9, 9))))
        assertEquals(listOf(Point(0, 90), Point(50, 0)), own.candidates(Point.ZERO, range).map { (it.place as SnapPlace.At).point })
        assertEquals(SnapId.Kind.OWN_SEGMENT, own.paths.single().id.kind)
    }

    @Test
    fun aBoxIsHeldByItsNearestSides() {
        val box = Box(0, 0, 100, 60)
        assertEquals(SnapSource.Held.Bounds(1, 1), box.heldAt(Point(50, 30)))
        assertEquals(SnapSource.Held.Bounds(0, 0), box.heldAt(Point.ZERO))
        assertEquals(SnapSource.Held.Bounds(2, 1), box.heldAt(Point(90, 40)))
    }
}
