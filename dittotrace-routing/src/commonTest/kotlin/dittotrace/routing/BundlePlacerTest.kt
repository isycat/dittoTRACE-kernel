package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.first
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundlePlacerTest {
    private val rules = MockRules()
    private val sizes = RouteSizes(trackWidth = 250_000, via = ViaForm(listOf(600_000), 300_000, BOTH))

    private fun Polyline.list(): List<Point> = indices.map(::get)

    /** Pads of the nets 1 to [count] side by side. */
    private fun row(count: Int, x: Int, y: Int, pitch: Int = 1_270_000, isUpright: Boolean = false, firstNet: Int = 1, step: Int = 1) =
        List(count) { i ->
            val by = i * pitch
            pad(if (isUpright) x else x + by, if (isUpright) y + by else y, firstNet + i * step, radius = 400_000)
        }

    private fun placer(world: World, starts: List<Solid>, mode: RouteMode = RouteMode.WALK_AROUND): BundlePlacer = BundlePlacer(
        world,
        RoutingSettings(mode),
        starts.map {
            BundleStart(it.at, it, sizes)
        },
    ).also { assertTrue(it.start(it.start, null)) }

    /** That the tracks go to the eight directions with wide corners alone, and keep clear of all and of each other. */
    private fun assertGood(placer: BundlePlacer, isPlain: Boolean = true) {
        val trial = placer.world.branch()
        for (line in placer.traces) {
            assertNull(trial.firstObstacle(line))
            trial.add(line.loose().also { it.removeVia() })
            line.via?.let { trial.add(it.with(lineage = Lineage())) }
            if (!isPlain) continue
            assertEquals(0, line.cornerCount(setOf(Corner.RIGHT, Corner.ACUTE, Corner.BACK)), "${line.path.list()}")
            for (i in 0 until line.segmentCount) {
                val by = line.path.segment(i).let { it.b - it.a }
                val step = assertNotNull(Direction.of(by)).step
                assertEquals(0L, by.cross(step), "$by")
            }
        }
    }

    @Test
    fun tracksComeTogetherAndTurnTogether() {
        val starts = row(6, 0, 0)
        val world = worldOf(rules, *starts.toTypedArray())
        val targets = listOf(
            Point(3_000_000, 12_000_000),
            Point(12_000_000, 15_000_000),
            Point(-9_000_000, 9_000_000),
            Point(25_000_000, 6_000_000),
            Point(3_175_000, -20_000_000),
            Point(-20_000_000, -7_000_000),
        )
        for (to in targets) {
            val placer = placer(world, starts)
            assertTrue(placer.move(to, null), "$to")
            assertGood(placer)
            assertEquals(starts.map { it.at }.toSet(), placer.traces.map { it.path.first() }.toSet())
            val ends = placer.traces.map { it.path.last() }.sortedWith(compareBy({ it.x }, { it.y }))
            for ((a, b) in ends.zipWithNext()) assertTrue((b - a).length in 449_990..450_010, "$to: ${(b - a).length}")
            assertTrue((placer.end - to).length < 1_500_000, "$to ${placer.end}")
        }
    }

    @Test
    fun theGapCanBeWider() {
        val starts = row(4, 0, 0)
        val placer = placer(worldOf(rules, *starts.toTypedArray()), starts)
        placer.gap = 500_000
        assertTrue(placer.move(Point(2_000_000, 12_000_000), null))
        val ends = placer.traces.map { it.path.last().x }.sorted()
        assertEquals(listOf(750_000, 750_000, 750_000), ends.zipWithNext { a, b -> b - a })
        assertGood(placer)
    }

    @Test
    fun cornersCanComeLate() {
        val starts = row(4, 0, 0)
        val placer = placer(worldOf(rules, *starts.toTypedArray()), starts)
        val to = Point(8_000_000, 20_000_000)
        placer.move(to, null)
        val early = placer.traces.map { it.path.list() }
        placer.flipPosture()
        assertGood(placer)
        assertEquals(to, placer.end)
        assertFalse(early == placer.traces.map { it.path.list() })
    }

    @Test
    fun theBundleGoesAroundWhatIsInTheWay() {
        val starts = row(5, 0, 0)
        val block = pad(2_540_000, 10_000_000, 99, radius = 1_000_000)
        val placer = placer(worldOf(rules, *(starts + block).toTypedArray()), starts)
        assertTrue(placer.move(Point(2_540_000, 20_000_000), null))
        assertGood(placer, isPlain = false)
        assertEquals(Point(2_540_000, 20_000_000), placer.end)
        // All go around the same side.
        assertEquals(1, placer.traces.map { line -> line.path.nearestPointAt(10_000_000) > 2_540_000 }.distinct().size)
    }

    private fun Polyline.nearestPointAt(y: Int): Int {
        val side = (0 until segmentCount).map(::segment).first { y in minOf(it.a.y, it.b.y)..maxOf(it.a.y, it.b.y) }
        return side.nearestPoint(Point(side.a.x, y)).x
    }

    @Test
    fun othersArePushedAsideOnlyWhileThatIsOn() {
        val starts = row(4, 0, 0)
        val other = track(Point(-6_000_000, 8_000_000), Point(10_000_000, 8_000_000), 50)
        val ends = listOf(pad(-6_000_000, 8_000_000, 50), pad(10_000_000, 8_000_000, 50))
        val world = worldOf(rules, *(starts + other + ends).toTypedArray())
        val placer = placer(world, starts, RouteMode.SHOVE)
        val to = Point(1_905_000, 7_900_000)
        assertTrue(placer.move(to, null))
        assertEquals(to, placer.end)
        assertGood(placer)
        assertFalse(other in placer.world.all)
        placer.change(RoutingSettings(RouteMode.WALK_AROUND))
        assertTrue(other in placer.world.all)
        assertGood(placer, isPlain = false)
        placer.change(RoutingSettings(RouteMode.SHOVE))
        assertEquals(to, placer.end)
        assertFalse(other in placer.world.all)
    }

    @Test
    fun lockedTracksStay() {
        val starts = row(3, 0, 0)
        val other = track(Point(-6_000_000, 8_000_000), Point(10_000_000, 8_000_000), 50).also { it.mark(Marks.LOCKED) }
        val placer = placer(worldOf(rules, *(starts + other).toTypedArray()), starts, RouteMode.SHOVE)
        placer.move(Point(1_270_000, 7_900_000), null)
        assertTrue(other in placer.world.all)
        assertGood(placer, isPlain = false)
    }

    @Test
    fun tracksEndAtTheirPads() {
        val starts = row(5, 0, 0)
        val layouts = listOf(
            row(5, 10_000_000, 20_000_000),
            row(5, 1_000_000, 20_000_000, pitch = 800_000 + 200_000),
            row(5, 20_000_000, 10_000_000, isUpright = true, firstNet = 5, step = -1),
        )
        for (goals in layouts) {
            val world = worldOf(rules, *(starts + goals).toTypedArray())
            val placer = placer(world, starts)
            placer.move(Point(3_000_000, 6_000_000), null)
            assertTrue(placer.move(goals[2].at, goals[2]))
            assertTrue(placer.isWhole)
            assertGood(placer)
            assertTrue(placer.fix(goals[2].at, goals[2]))
            val result = assertNotNull(placer.result())
            for (start in starts) {
                val goal = goals.single { it.net == start.net }
                assertTrue(result.jointsJoinedTo(assertNotNull(result.joint(start.at, start))).any { it.at == goal.at }, "${start.net}")
            }
        }
    }

    @Test
    fun theBundleGoesOnFromWhatIsFixed() {
        val starts = row(4, 0, 0)
        val placer = placer(worldOf(rules, *starts.toTypedArray()), starts)
        placer.move(Point(2_000_000, 10_000_000), null)
        assertFalse(placer.fix(placer.end, null))
        placer.move(Point(15_000_000, 14_000_000), null)
        assertGood(placer)
        assertFalse(placer.fix(placer.end, null))
        val whole = placer.traces.map { it.path.length }
        placer.move(Point(25_000_000, 25_000_000), null)
        assertGood(placer)
        for ((line, before) in placer.traces.zip(whole)) assertTrue(line.path.length > before)
        assertNotNull(placer.undo())
        assertNotNull(placer.undo())
        assertNull(placer.result())
        assertNull(placer.undo())
        assertTrue(placer.move(Point(2_000_000, 10_000_000), null))
        assertGood(placer)
    }

    @Test
    fun theBundleGoesThroughTheBoardByVias() {
        val starts = row(5, 0, 0, pitch = 900_000)
        for (how in ViaLine.entries) {
            val placer = placer(worldOf(rules, *starts.toTypedArray()), starts)
            placer.viaLine = how
            placer.placesVia = true
            assertTrue(placer.move(Point(2_000_000, 12_000_000), null), "$how")
            assertGood(placer)
            assertTrue(placer.traces.all { it.via != null })
            val levels = placer.traces.map { it.path.last().y }.distinct().size
            assertEquals(if (how == ViaLine.ROW) 1 else 5, levels)
            assertFalse(placer.fix(placer.end, null))
            assertTrue(placer.switchLayer(1))
            assertTrue(placer.move(Point(2_000_000, 30_000_000), null))
            assertGood(placer)
            assertFalse(placer.fix(placer.end, null))
            val result = assertNotNull(placer.result())
            assertEquals(5, result.all.count { it is RoutedVia })
            assertEquals(setOf(0, 1), result.all.filterIsInstance<RoutedSegment>().map { it.layers.start }.toSet())
        }
    }

    @Test
    fun tracksStopWhereThereIsNoWayOn() {
        val starts = row(3, 0, 0)
        val wall = track(Point(-90_000_000, 9_000_000), Point(90_000_000, 9_000_000), 50)
        val placer = placer(worldOf(rules, *(starts + wall).toTypedArray()), starts)
        assertTrue(placer.move(Point(1_270_000, 15_000_000), null))
        assertGood(placer, isPlain = false)
        assertTrue(placer.end.y in 7_000_000..8_700_000, "${placer.end}")
    }
}
