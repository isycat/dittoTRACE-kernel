package dittotrace.snapping

import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.Segment
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnapSceneTest {
    private val circle = SnapPath(id("circle"), Circle(Point.ZERO, 5))

    private fun id(name: String, feature: Int = 0) = SnapId(SnapId.Kind.ITEM, Uuid.ofName(name), feature)

    private fun box(x: Int, y: Int, width: Int, height: Int) = Box(x, y, x + width, y + height)

    private fun scene(vararg bounds: Pair<String, Box>) = SnapScene(emptyList(), bounds.map { (name, box) -> SnapBounds(id(name), box) })

    private fun List<SnapCandidate>.of(kind: SnapId.Kind) = filter { it.id.kind == kind }

    private fun List<SnapCandidate>.points() = map { (it.place as SnapPlace.At).point }

    private fun Point.turned() = Point(y, x)

    private fun Box.turned() = Box(top, left, bottom, right)

    @Test
    fun segmentsCrossPastTheirEndsOnlyWhenExtended() {
        val paths = listOf(
            SnapPath(id("horizontal"), Segment(Point.ZERO, Point(10, 0))),
            SnapPath(id("vertical"), Segment(Point(20, -10), Point(20, 10))),
        )
        val scene = SnapScene(paths)
        val source = SnapSource(Point(20, 0))
        assertTrue(scene.curvesNear(source, 25).none { it.nature == Nature.CROSSING })
        val extended = scene.curvesNear(source, 25, setOf(id("horizontal")))
        assertEquals(listOf(Point(20, 0)), extended.filter { it.nature == Nature.CROSSING }.points())
        assertEquals(Nature.EXTENSION, extended.single { it.id == id("horizontal") }.nature)
    }

    @Test
    fun crossingsKeepTheirNamesWhereverThePointIs() {
        val first = id("first", 2)
        val second = id("second").copy(branch = 3)
        val scene = SnapScene(listOf(SnapPath(first, Circle(Point(-3, 0), 5)), SnapPath(second, Circle(Point(3, 0), 5))))

        fun crossings(at: Point, radius: Int): Map<Point, SnapId> {
            val found = scene.curvesNear(SnapSource(at), radius).filter { it.nature == Nature.CROSSING }
            return found.associate { (it.place as SnapPlace.At).point to it.id }
        }
        val above = crossings(Point(0, 10), 20)
        assertEquals(setOf(Point(0, 4), Point(0, -4)), above.keys)
        assertEquals(above, crossings(Point(0, -10), 20))
        for (id in above.values) assertEquals(SnapId.crossing(first, second, id.branch), id)
        assertEquals(mapOf(Point(0, 4) to above[Point(0, 4)]), crossings(Point(0, 4), 1))
    }

    @Test
    fun anExtensionGoesOneWay() {
        val scene = SnapScene(listOf(SnapPath(id("line"), Ray(Point.ZERO, Point(10, 0)), isExtension = true)))
        assertEquals(emptyList(), scene.curvesNear(SnapSource(Point(-20, 0)), 10))
        val found = scene.curvesNear(SnapSource(Point(5, 2)), 10)
        assertEquals(Nature.EXTENSION, found.single().nature)
        assertEquals(Point(5, 0), SnapResolver().resolve(Point(5, 2), found).at)
    }

    @Test
    fun onlyWhatMovesIsLeftOut() {
        val moving = SnapPath(id("polygon", 1), Segment(Point.ZERO, Point(10, 0)))
        val still = SnapPath(id("polygon", 2), Segment(Point(0, 10), Point(10, 10)))
        val source = SnapSource(Point(5, 5), moving = setOf(moving.id))
        assertEquals(listOf(still.id), SnapScene(listOf(moving, still)).curvesNear(source, 20).map { it.id })
    }

    @Test
    fun aCircleIsMetSquarelyOnBothSides() {
        val found = SnapScene(
            listOf(circle),
        ).contactsNear(SnapSource(Point(8, 1), leg = Point(10, 0)), 20, tangents = false, normals = true)
        assertEquals(listOf(Point(5, 0), Point(-5, 0)), found.points())
        val near = SnapSource(Point(5, 0), leg = Point(10, 0))
        val withTangents = SnapScene(listOf(circle)).contactsNear(near, 20, tangents = true, normals = true)
        assertEquals(
            listOf(SnapId.Kind.TANGENT, SnapId.Kind.TANGENT, SnapId.Kind.NORMAL, SnapId.Kind.NORMAL),
            withTangents.map {
                it.id.kind
            },
        )
        assertEquals(found.map { it.id }, withTangents.of(SnapId.Kind.NORMAL).map { it.id })
    }

    @Test
    fun tangentsTouchTheCircle() {
        val scene = SnapScene(listOf(SnapPath(id("circle"), Circle(Point.ZERO, 3000))))
        val found = scene.contactsNear(SnapSource(Point(1800, 2400), leg = Point(5000, 0)), 5000, tangents = true, normals = false)
        assertEquals(setOf(Point(1800, 2400), Point(1800, -2400)), found.points().toSet())
        assertEquals(SnapGuide(Point(5000, 0), Point(1800, 2400)), found.minBy { it.offset }.guides.single())
    }

    @Test
    fun anArcIsNotMetPastItsEnds() {
        val arc = SnapPath(id("arc"), Arc.ofCenter(Point(5, 0), Point(0, 5), Point.ZERO))
        val source = SnapSource(Point(5, 1), leg = Point(10, 0))
        val found = SnapScene(listOf(arc)).contactsNear(source, 20, tangents = false, normals = true)
        assertTrue(found.points().single().x > 0)
        assertEquals(found.points().single(), SnapResolver().resolve(source.at, found).at)
    }

    @Test
    fun aCircleGoesTogetherWithTheGrid() {
        val source = SnapSource(Point(4, 4))
        val grid = SnapCandidate(id("grid"), Tier.GRID, Nature.GRID_AXIS, SnapPlace.AtY(3), 1.0)
        val result = SnapResolver().resolve(source.at, SnapScene(listOf(circle)).curvesNear(source, 20) + grid)
        assertEquals(Point(4, 3), result.at)
        assertEquals(setOf(circle.id, grid.id), result.accepted.toSet())
        assertEquals(0, result.freedom)
    }

    @Test
    fun nearIsFoundAmongManyWithoutTheRest() {
        val paths = List(10_000) { SnapPath(id("$it"), Segment(Point(0, it % 20), Point(50, it % 20))) }
        assertEquals(64, SnapScene(paths).curvesNear(SnapSource(Point(10, 0)), 25).size)
    }

    @Test
    fun boxesLineUp() {
        val source = SnapSource(Point(45, 45), bounds = box(40, 40, 10, 10))
        val found = scene("target" to box(0, 0, 20, 20)).alignmentsNear(source, 50)
        assertTrue(found.any { it.place == SnapPlace.AtY(25) })
        assertEquals(Point(5, 45), SnapResolver().resolve(source.at, listOf(found.first { it.place == SnapPlace.AtX(5) })).at)
        assertEquals(1, SnapResolver().resolve(source.at, found).accepted.count { it.kind == SnapId.Kind.BOUNDS_X })
        assertEquals(1, SnapResolver().resolve(source.at, found).accepted.count { it.kind == SnapId.Kind.BOUNDS_Y })
    }

    @Test
    fun theBoxGoesAlongWithThePoint() {
        val source = SnapSource(Point(45, 48), bounds = box(5, 5, 10, 10), grip = Point(45, 45))
        val middles = scene("target" to box(0, 0, 20, 20)).alignmentsNear(source, 50).single {
            it.id.kind == SnapId.Kind.BOUNDS_Y &&
                it.id.feature == 4
        }
        assertEquals(SnapPlace.AtY(45), middles.place)
        assertEquals(listOf(SnapGuide(Point(0, 10), Point(20, 10))), middles.guides)
        assertEquals(45, SnapResolver(sticky = setOf(middles.id)).resolve(source.at, listOf(middles)).at.y)
    }

    @Test
    fun whatIsHeldLinesUpFirst() {
        val held = SnapSource(Point(45, 45), bounds = box(40, 40, 10, 10), held = SnapSource.Held.Bounds(1, 1))
        val found = scene("target" to box(0, 0, 20, 20)).alignmentsNear(held, 50).of(SnapId.Kind.BOUNDS_X)
        assertEquals(0, found.single { it.id.feature == 4 }.affinity)
        assertEquals(1, found.single { it.id.feature == 0 }.affinity)

        val pads = SnapScene(emptyList(), listOf(SnapBounds(id("target"), box(0, 0, 20, 20))), listOf(SnapPoint(id("pad"), Point(0, 10))))
        val byPad = pads.alignmentsNear(SnapSource(Point(2, 40), bounds = box(2, 35, 10, 10), held = SnapSource.Held.Anchor), 50)
        val pad = byPad.of(SnapId.Kind.POINT_X).single()
        assertEquals(SnapPlace.AtX(0) to 0, pad.place to pad.affinity)
        assertTrue(byPad.of(SnapId.Kind.BOUNDS_X).all { it.affinity > 0 })
    }

    @Test
    fun manyBoxesGiveAFewCandidates() {
        val crowd = Array(1000) { "$it" to box(it % 5, it % 7, 20, 20) }
        assertEquals(128, scene(*crowd).alignmentsNear(SnapSource(Point(10, 10), bounds = box(0, 0, 20, 20)), 50).size)
        val row = Array(1000) { "$it" to box(it * 30, 0, 10, 10) }
        assertEquals(128, scene(*row).gapsNear(SnapSource(Point(0, 5), bounds = box(-10, 0, 10, 10)), 100_000).size)
    }

    /** The candidates found by looking at every side of every box. */
    @Test
    fun theNearestSidesAreFoundAmongMany() {
        val random = Random(5)
        for (size in listOf(3, 30, 300)) {
            val boxes =
                List(size) { SnapBounds(id("$it"), box(random.nextInt(60), random.nextInt(60), random.nextInt(9), random.nextInt(9))) }
            for (held in listOf(null, SnapSource.Held.Bounds(2, 0))) {
                val moving = box(random.nextInt(60), random.nextInt(60), 7, 5)
                val source = SnapSource(Point(moving.left, moving.top), bounds = moving, held = held, moving = setOf(boxes[1].id))
                val sides = intArrayOf(moving.left, moving.center.x, moving.right)
                val all = boxes.filter { it !== boxes[1] }.flatMap { target ->
                    val its = intArrayOf(target.bounds.left, target.bounds.center.x, target.bounds.right)
                    List(9) { abs(its[it % 3] - sides[it / 3]) to target.id.derived(SnapId.Kind.BOUNDS_X, it) }
                }.filter { it.first <= 20 }
                fun key(id: SnapId) = if (held == null || id.feature == 8) 0 else 1
                val nearest = all.map { key(it.second) to it.first }.sortedWith(compareBy({ it.first }, { it.second })).take(64)
                val found = SnapScene(emptyList(), boxes).alignmentsNear(source, 20).of(SnapId.Kind.BOUNDS_X)
                assertEquals(nearest, found.map { it.affinity to (it.offset * 20 + 0.5).toInt() })
                assertTrue(all.map { it.second }.containsAll(found.map { it.id }))
                assertEquals(found.size, found.distinctBy { it.id }.size)
            }
        }
    }

    @Test
    fun bothAxesWorkAlike() {
        fun turned(candidate: SnapCandidate): SnapCandidate {
            val kind = SnapId.Kind.valueOf(
                candidate.id.kind.name.let {
                    if (it.endsWith("X")) it.dropLast(1) + "Y" else it.dropLast(1) + "X"
                },
            )
            val place = candidate.place.let { if (it is SnapPlace.AtX) SnapPlace.AtY(it.x) else SnapPlace.AtX((it as SnapPlace.AtY).y) }
            val guides = candidate.guides.map { it.copy(start = it.start.turned(), end = it.end.turned()) }
            return candidate.copy(id = candidate.id.copy(kind = kind), place = place, guides = guides)
        }
        val bounds = listOf(SnapBounds(id("first"), box(0, 0, 10, 12)), SnapBounds(id("second"), box(30, 1, 10, 9)))
        val pad = SnapPoint(id("pad"), Point(33, 6))
        val upright = SnapScene(emptyList(), bounds, listOf(pad))
        val lying = SnapScene(emptyList(), bounds.map { it.copy(bounds = it.bounds.turned()) }, listOf(pad.copy(at = pad.at.turned())))
        for (held in listOf(null, SnapSource.Held.Bounds(2, 0), SnapSource.Held.Anchor)) {
            val source = SnapSource(Point(53, 7), bounds = box(50, 2, 10, 8), grip = Point(55, 6), held = held)
            val other = source.copy(
                at = source.at.turned(),
                bounds = source.bounds!!.turned(),
                grip = source.grip!!.turned(),
                held = if (held is SnapSource.Held.Bounds) SnapSource.Held.Bounds(held.y, held.x) else held,
            )
            assertEquals(upright.alignmentsNear(source, 100).toSet(), lying.alignmentsNear(other, 100).map(::turned).toSet())
            assertEquals(upright.gapsNear(source, 100).toSet(), lying.gapsNear(other, 100).map(::turned).toSet())
            assertEquals(setOf(-1, 0, 1), upright.gapsNear(source, 100).map { it.id.branch }.toSet())
        }
    }

    @Test
    fun aBoxIsCenteredBetweenItsNeighbours() {
        fun check(boxes: SnapScene, at: Point, moving: Box, kind: SnapId.Kind, place: SnapPlace, vararg guides: SnapGuide) {
            val found = boxes.gapsNear(SnapSource(at, bounds = moving), 100).of(kind).single()
            assertEquals(place, found.place)
            if (guides.isNotEmpty()) assertEquals(guides.toList(), found.guides)
        }
        val row = scene("left" to box(0, 0, 10, 10), "right" to box(30, 0, 10, 10))
        val across = arrayOf(SnapGuide(Point(10, 10), Point(15, 10), true), SnapGuide(Point(25, 10), Point(30, 10), true))
        check(row, Point(55, 5), box(50, 0, 10, 10), SnapId.Kind.EQUAL_GAP_X, SnapPlace.AtX(20), *across)
        check(row, Point(52, 2), box(50, 0, 10, 10), SnapId.Kind.EQUAL_GAP_X, SnapPlace.AtX(17))
        val column = scene("top" to box(0, 0, 10, 10), "bottom" to box(0, 30, 10, 10))
        val down = arrayOf(SnapGuide(Point(10, 10), Point(10, 15), true), SnapGuide(Point(10, 25), Point(10, 30), true))
        check(column, Point(5, 55), box(0, 50, 10, 10), SnapId.Kind.EQUAL_GAP_Y, SnapPlace.AtY(20), *down)
        val byAnchor = SnapSource(Point(52, 2), bounds = box(50, 0, 10, 10), held = SnapSource.Held.Anchor)
        assertEquals(0, row.gapsNear(byAnchor, 100).of(SnapId.Kind.EQUAL_GAP_X).single().affinity)
    }

    @Test
    fun aGapIsCopiedOnBothSides() {
        val scene = scene("first" to box(0, 0, 10, 10), "second" to box(20, 0, 10, 10))
        fun check(at: Int, place: Int, vararg guides: Pair<Int, Int>) {
            val found = scene.gapsNear(SnapSource(Point(at, 5), bounds = box(at - 5, 0, 10, 10)), 20).of(SnapId.Kind.COPIED_GAP_X).single()
            assertEquals(SnapPlace.AtX(place), found.place)
            assertEquals(guides.map { (from, to) -> SnapGuide(Point(from, 10), Point(to, 10), true) }, found.guides)
        }
        check(44, 45, 10 to 20, 30 to 40)
        check(-14, -15, -10 to 0, 10 to 20)
    }

    @Test
    fun whatIsInTheMovedItemIsLeftOut() {
        val selection = id("selection").target
        val scene = SnapScene(emptyList(), listOf(SnapBounds(id("child"), box(0, 0, 10, 10), selection)))
        val source = SnapSource(Point(12, 5), bounds = box(10, 0, 10, 10), item = selection)
        assertEquals(emptyList(), scene.alignmentsNear(source, 50))
        assertEquals(emptyList(), scene.gapsNear(source, 50))
    }
}
