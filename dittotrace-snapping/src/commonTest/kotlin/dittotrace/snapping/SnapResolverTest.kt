package dittotrace.snapping

import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class SnapResolverTest {
    private fun id(name: String) = SnapId(SnapId.Kind.ITEM, Uuid.ofName(name))

    private fun at(name: String, x: Int, y: Int, offset: Double, nature: Nature = Nature.CONSTRUCTED_POINT, tier: Tier = Tier.OBJECT) =
        SnapCandidate(id(name), tier, nature, SnapPlace.At(Point(x, y)), offset)

    private fun along(name: String, through: Point, direction: RealPoint, offset: Double, tier: Tier = Tier.ANGLE) = SnapCandidate(
        id(name),
        tier,
        if (tier ==
            Tier.ANGLE
        ) {
            Nature.ANGLE_BRANCH
        } else {
            Nature.CURVE
        },
        SnapPlace.Along(through, direction),
        offset,
    )

    private fun atX(name: String, x: Int, offset: Double, nature: Nature = Nature.LAYOUT, tier: Tier = Tier.OBJECT) =
        SnapCandidate(id(name), tier, nature, SnapPlace.AtX(x), offset)

    private fun atY(name: String, y: Int, offset: Double, nature: Nature = Nature.LAYOUT, tier: Tier = Tier.OBJECT) =
        SnapCandidate(id(name), tier, nature, SnapPlace.AtY(y), offset)

    private fun gridX(name: String, x: Int, offset: Double) = atX(name, x, offset, Nature.GRID_AXIS, Tier.GRID)

    private fun gridY(name: String, y: Int, offset: Double) = atY(name, y, offset, Nature.GRID_AXIS, Tier.GRID)

    private fun SnapResult.check(at: Point, vararg accepted: String, status: SnapResult.Status = SnapResult.Status.OK) {
        assertEquals(status, this.status)
        assertEquals(accepted.map(::id).toSet(), this.accepted.toSet())
        assertEquals(at, this.at)
    }

    private fun ok(at: Point, freedom: Int = 2) = SnapResult(SnapResult.Status.OK, at, freedom)

    private fun impossible(at: Point) = SnapResult(SnapResult.Status.IMPOSSIBLE, at)

    @Test
    fun relationsOfTheDrawingGoFirst() = SnapResolver().resolve(
        Point(18, 19),
        listOf(
            at("cursor", 18, 19, 0.0, Nature.CURSOR, Tier.CURSOR),
            at("object", 20, 20, 1.0, Nature.CURVE),
            at("authored", 10, 10, 20.0, Nature.ANCHOR, Tier.AUTHORED),
        ),
    ).check(Point(10, 10), "authored")

    @Test
    fun anAngleIsNotGivenUpForAnObject() = SnapResolver().resolve(
        Point(12, 4),
        listOf(along("angle", Point.ZERO, RealPoint(1.0, 0.0), 4.0), at("object", 10, 5, 1.0), gridX("grid-x", 10, 2.0)),
    ).check(Point(10, 0), "angle", "grid-x")

    @Test
    fun objectsOnBothAxesGoTogether() {
        val result = SnapResolver().resolve(Point(14, 17), listOf(atX("align-x", 10, 4.0), atY("align-y", 20, 3.0)))
        result.check(Point(10, 20), "align-x", "align-y")
        assertEquals(0, result.freedom)
    }

    @Test
    fun theGridAxisThatFitsTheAngleIsKept() = SnapResolver().resolve(
        Point(9, 13),
        listOf(along("angle", Point.ZERO, RealPoint(1.0, 1.0), 3.0), gridX("grid-x", 10, 1.0), gridY("grid-y", 15, 2.0)),
    ).check(Point(10, 10), "angle", "grid-x")

    @Test
    fun linesThatMeetOutOfRangeDoNotGoTogether() {
        val result = SnapResolver().resolve(
            Point(142936256, 71674527),
            listOf(
                along("a", Point(142470148, 74198721), RealPoint(1006370.0, -3755829.0), 0.25851349837571413, Tier.OBJECT),
                along("b", Point(141987238, 74262298), RealPoint(1006358.0, -3755779.0), 0.31431204619285724, Tier.OBJECT),
            ),
        )
        result.check(Point(143132419, 71727089), "a")
        assertEquals(1, result.freedom)
    }

    @Test
    fun nearlyParallelLinesMeetFarAway() {
        val lines = listOf(
            along("a", Point.ZERO, RealPoint(1.0, 0.0), 0.0, Tier.OBJECT),
            along("b", Point(0, 1000), RealPoint(1.0, 0.001), 5.0, Tier.OBJECT),
        )
        val result = SnapResolver().resolve(Point(10, 0), lines)
        result.check(Point(-1_000_000, 0), "a", "b")
        assertEquals(0, result.freedom)
    }

    @Test
    fun theNameDecidesBetweenEquals() {
        val result = SnapResolver().resolve(Point.ZERO, listOf(at("z", 5, 5, 1.0), at("a", 6, 6, 1.0)))
        assertEquals(listOf(minOf(id("a"), id("z"))), result.accepted)
    }

    @Test
    fun theOrderOfTheCandidatesDoesNotCount() {
        for (from in listOf(Point.ZERO, Point(3, 5), Point(7, 9), Point(11, 13))) {
            val candidates = listOf(atX("x-z", from.x + 2, 0.2), atX("x-a", from.x + 1, 0.2), gridY("y", from.y - 1, 0.1))
            assertEquals(SnapResolver().resolve(from, candidates), SnapResolver().resolve(from, candidates.asReversed()))
        }
    }

    @Test
    fun affinityGoesBeforeDistance() {
        val candidates = listOf(atX("far", 8, 0.32), atX("near", 1, 0.04).copy(affinity = 1))
        assertEquals(listOf(id("far")), SnapResolver().resolve(Point.ZERO, candidates).accepted)
        val resolver = SnapResolver { from, tried ->
            when (tried.lastOrNull()?.id) {
                null -> ok(from)
                id("far") -> impossible(from)
                else -> ok(Point((tried.last().place as SnapPlace.AtX).x, 0), 1)
            }
        }
        resolver.resolve(Point.ZERO, candidates).check(Point(1, 0), "near")
    }

    @Test
    fun nothingIsAddedToAPointThatCannotMove() = SnapResolver().resolve(
        Point(9, 9),
        listOf(at("anchor", 10, 10, 1.0, Nature.ANCHOR), atX("alignment", 10, 1.0)),
    ).check(Point(10, 10), "anchor")

    @Test
    fun oneAngleIsKeptOfSeveral() = SnapResolver().resolve(
        Point(10, 4),
        listOf(along("horizontal", Point.ZERO, RealPoint(1.0, 0.0), 4.0), along("vertical", Point.ZERO, RealPoint(0.0, 1.0), 10.0)),
    ).check(Point(10, 0), "horizontal")

    @Test
    fun eachTrialStartsFromTheSameBase() {
        var calls = 0
        val resolver = SnapResolver { from, tried ->
            calls++
            when (tried.lastOrNull()?.id) {
                null -> ok(from)
                id("object") -> impossible(from)
                id("grid-x") -> ok(Point(10, 0), 0)
                else -> ok(Point(12, 0), 1)
            }
        }
        val candidates = listOf(along("angle", Point.ZERO, RealPoint(1.0, 0.0), 4.0), at("object", 10, 5, 1.0), gridX("grid-x", 10, 2.0))
        resolver.resolve(Point(12, 4), candidates).check(Point(10, 0), "angle", "grid-x")
        assertEquals(4, calls)
    }

    @Test
    fun whatMattersMostIsTriedHoweverLongItTakes() {
        val clock = TestTimeSource()
        val resolver = SnapResolver(retained = id("retained"), clock = clock) { from, tried ->
            if (tried.isNotEmpty()) clock += 3.milliseconds
            ok(from)
        }
        resolver.resolve(
            Point(8, 3),
            listOf(
                along("angle-a", Point.ZERO, RealPoint(1.0, 0.0), 3.0),
                along("angle-b", Point.ZERO, RealPoint(1.0, 1.0), 4.0),
                at("retained", 8, 0, 3.0, Nature.CURVE),
                atX("intrinsic", 8, 0.0, Nature.ANCHOR),
                atY("optional", 0, 3.0, Nature.CURVE),
            ),
        ).check(Point(8, 3), "angle-a", "retained", "intrinsic", status = SnapResult.Status.OUT_OF_TIME)
    }

    @Test
    fun theLastAngleIsHeldOnTo() {
        val branches = listOf(
            along("horizontal", Point.ZERO, RealPoint(1.0, 0.0), 0.16),
            along("diagonal", Point.ZERO, RealPoint(1.0, 1.0), 0.02),
        )
        assertEquals(listOf(id("horizontal")), SnapResolver(retained = id("horizontal")).resolve(Point(10, 4), branches).accepted)
    }

    @Test
    fun whatWasSnappedToIsHeldForAWhile() {
        fun accepted(offset: Double) = SnapResolver(sticky = setOf(id("held")))
            .resolve(Point(4, 0), listOf(atX("held", 0, offset), atX("nearer", 5, 0.02))).accepted
        assertEquals(listOf(id("held")), accepted(0.16))
        assertEquals(listOf(id("nearer")), accepted(0.5))
    }

    @Test
    fun anAnchorGoesBeforeWhatWasSnappedTo() = SnapResolver(retained = id("retained")).resolve(
        Point(3, 4),
        listOf(at("retained", 10, 10, 0.0, Nature.CURVE), at("anchor", 2, 2, 1.0, Nature.ANCHOR)),
    ).check(Point(2, 2), "anchor")

    @Test
    fun noTrialStartsOnceTimeIsOut() {
        val clock = TestTimeSource()
        var trials = 0
        val resolver = SnapResolver(clock = clock) { from, _ ->
            if (++trials == 2) clock += 9.milliseconds
            ok(from)
        }
        val result = resolver.resolve(Point(4, 6), listOf(atX("first", 4, 0.0, Nature.CURVE), atY("second", 6, 0.0, Nature.CURVE)))
        assertEquals(2, trials)
        assertEquals(SnapResult.Status.OUT_OF_TIME, result.status)
        assertEquals(listOf(minOf(id("first"), id("second"))), result.accepted)
    }

    @Test
    fun theGridIsStillTriedOnceTimeIsOut() {
        val clock = TestTimeSource()
        var slow = 0
        val resolver = SnapResolver(clock = clock) { from, tried ->
            if (tried.any { it.tier != Tier.GRID }) {
                slow++
                clock += 9.milliseconds
                impossible(from)
            } else {
                SnapResolver.FREELY(from, tried)
            }
        }
        val candidates = listOf(
            at("slow-a", 14, 26, 0.1, Nature.CURVE),
            at("slow-b", 12, 28, 0.2, Nature.CURVE),
            gridX("grid-x", 10, 3.0),
            gridX("grid-x-alt", 12, 3.5),
            gridY("grid-y", 30, 4.0),
        )
        resolver.resolve(Point(13, 27), candidates).check(Point(10, 30), "grid-x", "grid-y", status = SnapResult.Status.OUT_OF_TIME)
        assertEquals(1, slow)
    }

    @Test
    fun theGuidesOfWhatIsKeptAreShown() {
        val guides = listOf(SnapGuide(Point.ZERO, Point(5, 0), true), SnapGuide(Point(10, 0), Point(15, 0), true))
        val other = listOf(SnapGuide(Point(20, 0), Point(25, 0), true))
        val candidates = listOf(atX("rejected", 20, 0.5).copy(guides = other), atX("accepted", 12, 0.1).copy(guides = guides))
        assertEquals(guides, SnapResolver().resolve(Point(10, 10), candidates).guides)
    }

    @Test
    fun aBaseThatBreaksItsRelationsEndsTheSearch() {
        val conflict = SnapResult(SnapResult.Status.BASE_CONFLICT, Point(1, 1))
        assertEquals(conflict, SnapResolver { _, _ -> conflict }.resolve(Point(1, 1), listOf(atX("x", 2, 0.1))))
    }

    @Test
    fun curvesMeetEachOtherAndLines() {
        val arc = Arc(Point(500, 0), Point(300, 400), Point(-300, 400), 0)
        val circle = SnapPlace.On(Circle(Point(600, 0), 500))
        assertEquals(Point(300, 400), meetingPlace(Point(310, 390), listOf(circle, SnapPlace.On(arc)))?.at)
        assertEquals(Point(0, 500), meetingPlace(Point(10, 490), listOf(SnapPlace.On(arc), SnapPlace.AtX(0)))?.at)
        assertNull(meetingPlace(Point(10, 490), listOf(SnapPlace.On(arc), SnapPlace.AtY(-100))), "the arc ends above the line")
        assertNull(meetingPlace(Point.ZERO, listOf(circle, SnapPlace.AtX(0))))
    }
}
