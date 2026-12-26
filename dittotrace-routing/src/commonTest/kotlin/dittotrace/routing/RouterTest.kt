package dittotrace.routing

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.changeTo
import dittotrace.board.moved
import dittotrace.board.project.openBoard
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.TrackItem
import dittotrace.geometry.Point
import dittotrace.model.Document
import dittotrace.model.Layer
import dittotrace.model.Outcome
import dittotrace.testkit.kicadFile
import dittotrace.work.Progress
import dittotrace.work.StopSign
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class RouterTest {
    private val folder = "qa/data/pcbnew/pns_regressions"

    private fun router(board: String, mode: RouteMode): Router {
        val opened = assertNotNull(
            openBoard("$folder/boards/$board.kicad_pcb", StillWorld) { if (it.endsWith(".kicad_pcb")) kicadFile(it) else null },
        )
        return Router(opened.rules, RoutingSettings(mode, usesSmartPads = false, shoveTime = Duration.INFINITE), Random(1))
    }

    private fun Router.told(): List<String> = book.let { Router(it, settings) }.let { fresh ->
        listOf(this, fresh).map { router ->
            router.pieces().sorted().joinToString("\n")
        }
    }

    private fun Router.route(from: Point, to: Point) {
        val item = at(from).firstOrNull { it is Solid && it.isRoutable }
        val sizes = sizes(SizeChoices(), item, Layer.FRONT_COPPER, from)
        assertNull(startTrack(from, item, Layer.FRONT_COPPER, sizes))
        assertTrue(move(to))
        fix(to, isLast = true)
    }

    @Test
    fun aRouteIsPutOnTheBoard() {
        val router = router("simple", RouteMode.SHOVE)
        val before = router.board
        router.route(Point(167_820_000, 92_710_000), Point(165_600_000, 109_900_000))
        assertEquals(before, router.board)
        val changes = assertNotNull(router.changes())
        val after = router.commit()
        assertFalse(router.isRouting)
        assertEquals(changes.removed, changes.removed - after.handles.keys)
        assertEquals(before.items.size - changes.removed.size + changes.added.size, after.items.size)
        assertEquals(after.items.size, after.handles.size)
    }

    @Test
    fun theRouterGoesOnFromTheNewBoard() {
        val router = router("simple", RouteMode.SHOVE)
        router.route(Point(167_820_000, 92_710_000), Point(165_600_000, 109_900_000))
        router.commit()
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
    }

    @Test
    fun aDroppedRouteChangesNothing() {
        val router = router("simple", RouteMode.SHOVE)
        val before = router.board
        router.route(Point(167_820_000, 92_710_000), Point(165_600_000, 109_900_000))
        router.stop()
        assertEquals(before, router.commit())
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
    }

    @Test
    fun aRouteIsAsWideAsTheTrackItStartsFrom() {
        val router = router("simple", RouteMode.SHOVE)
        val view = router.book.facts.view
        view.forEach { item ->
            val track = item.item as? Track ?: return@forEach
            val sizes = router.sizes(SizeChoices(), router.itemOf(item), track.layer, track.start)
            assertEquals(track.width, sizes.trackWidth)
            val chosen = router.sizes(
                SizeChoices(trackWidth = 777_000, followsTrack = false),
                router.itemOf(item),
                track.layer,
                track.start,
            )
            assertEquals(777_000, chosen.trackWidth)
        }
    }

    @Test
    fun holesWithoutCopperCanNotBeRoutedFrom() {
        val router = router("ultrasound", RouteMode.WALK_AROUND)
        var count = 0
        router.book.facts.view.forEach { item ->
            if (item !is PadItem || item.item.kind != Pad.Kind.HOLE) return@forEach
            count++
            val solid = router.itemOf(item)
            val sizes = router.sizes(SizeChoices(), solid, Layer.FRONT_COPPER, item.placed.at)
            assertEquals(RouteRefusal.UNPLATED_HOLE, router.startTrack(item.placed.at, solid, Layer.FRONT_COPPER, sizes))
        }
        assertTrue(count > 0)
    }

    @Test
    fun aFootprintMovesWithItsTracks() {
        val router = router("simple", RouteMode.SHOVE)
        val footprints = ArrayList<FootprintItem>()
        router.book.facts.view.forEach { if (it is FootprintItem) footprints += it }
        val footprint = footprints.maxBy { it.pads.size }
        val before = footprint.item.at
        val by = Point(150_000, 50_000)
        assertNull(router.startDrag(before, listOf(footprint)))
        assertTrue(router.move(before + by))
        assertTrue(router.fix(before + by, isLast = true))
        val after = router.commit()
        val moved = after.all<Footprint>().single { it.id == footprint.item.id }
        assertEquals(footprint.item.moved(by), moved)
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
    }

    @Test
    fun aPadCanMoveWithoutItsFootprint() {
        val router = router("simple", RouteMode.SHOVE)
        val pads = ArrayList<PadItem>()
        router.book.facts.view.forEach { if (it is PadItem) pads += it }
        val pad = pads.first()
        val by = Point(150_000, 50_000)
        assertNull(router.startDrag(pad.placed.at, listOf(pad)))
        assertTrue(router.move(pad.placed.at + by))
        assertTrue(router.fix(pad.placed.at + by, isLast = true))
        val after = router.commit()
        val footprint = checkNotNull(pad.parent).item
        val moved = after.all<Footprint>().single { it.id == footprint.id }
        assertEquals(footprint.at, moved.at)
        assertEquals(1, footprint.pads.zip(moved.pads).count { (old, new) -> old != new })
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
    }

    @Test
    fun aRouteIsFinishedByItself() {
        val router = router("simple", RouteMode.SHOVE)
        val pads = ArrayList<PadItem>()
        router.book.facts.view.forEach { if (it is PadItem && it.item.net > 0) pads += it }
        val pad = pads.first { pad ->
            val from = pad.placed.at
            val item = router.itemOf(pad)
            val sizes = router.sizes(SizeChoices(), item, Layer.FRONT_COPPER, from)
            router.startTrack(from, item, Layer.FRONT_COPPER, sizes) == null && router.move(from + Point(300_000, 1_000_000)) &&
                router.nextAnchor() != null
        }
        assertEquals(pad.item.net, router.nextAnchor()?.item?.net)
        if (!router.finish()) assertNull(router.continueFromEnd()) else router.commit()
        router.stop()
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
    }

    @Test
    fun aTrackIsCutInTwo() {
        val router = router("simple", RouteMode.SHOVE)
        val tracks = ArrayList<TrackItem>()
        router.book.facts.view.forEach { if (it is TrackItem) tracks += it }
        val track = tracks.maxBy { (it.item.end - it.item.start).length }
        val middle = (track.item.start + track.item.end) / 2
        val before = router.board.items.size
        val after = router.breakTrack(track, middle)
        assertEquals(before + 1, after.items.size)
        assertEquals(2, after.all<Track>().count { it.start == middle || it.end == middle })
    }

    @Test
    fun thingsNearThePointerAreFound() {
        val router = router("simple", RouteMode.SHOVE)
        val pads = ArrayList<PadItem>()
        router.book.facts.view.forEach { if (it is PadItem) pads += it }
        val solid = assertNotNull(router.itemOf(pads.first()))
        val beside = Point(checkNotNull(solid.shape(solid.layers.start)).box.right + 10_000, solid.anchor(0).y)
        assertFalse(solid in router.at(beside))
        assertTrue(solid in router.near(beside, 20_000))
        assertFalse(solid in router.near(beside, 5_000))
    }

    @Test
    fun aMoveThatIsStoppedLeavesARouteToGoOnWith() {
        val to = Point(165_600_000, 109_900_000)
        for (mode in listOf(RouteMode.SHOVE, RouteMode.WALK_AROUND)) {
            for (patience in listOf(0, 1, 2, 5, 20)) {
                val router = router("simple", mode)
                val before = router.board
                var asked = 0
                val start = Point(167_820_000, 92_710_000)
                val item = router.at(start).firstOrNull { it is Solid && it.isRoutable }
                val sizes = router.sizes(SizeChoices(), item, Layer.FRONT_COPPER, start)
                assertNull(router.startTrack(start, item, Layer.FRONT_COPPER, sizes))
                router.stopSign = StopSign { asked++ >= patience }
                router.move(to)
                assertTrue(asked > 0)
                assertEquals(before, router.board)
                router.stopSign = StopSign.NEVER
                assertTrue(router.move(to), "$mode after $patience")
                router.fix(to, isLast = true)
                assertTrue(router.commit().handles.keys != before.handles.keys)
                val (kept, fresh) = router.told()
                assertEquals(fresh, kept)
            }
        }
    }

    @Test
    fun aRouteIsAStepThatCanBeUndone() {
        val router = router("simple", RouteMode.SHOVE)
        val document = Document(router.board)
        router.route(Point(167_820_000, 92_710_000), Point(165_600_000, 109_900_000))
        document.run(document.current.changeTo(router.commit(), "Route Track"))
        assertEquals(router.board.handles, document.current.handles)
        document.undo()
        router.sync(router.book.after(document.current))
        val (kept, fresh) = router.told()
        assertEquals(fresh, kept)
        router.route(Point(167_820_000, 92_710_000), Point(165_600_000, 109_900_000))
        assertTrue(document.run(document.current.changeTo(router.commit(), "Route Track")) is Outcome.Done)
    }

    private fun Router.parts(): List<FootprintItem> = ArrayList<FootprintItem>().also { found ->
        book.facts.view.forEach { if (it is FootprintItem) found += it }
    }

    @Test
    fun severalTracksAreRoutedAtOnce() {
        val router = router("simple", RouteMode.SHOVE)
        val part = router.parts().maxBy { it.pads.size }
        val starts = router.bundleStarts(listOf(part), Layer.FRONT_COPPER).filter { it.net > 0 }.distinctBy { it.net }.take(3)
        assertNull(router.startSeveral(starts, Layer.FRONT_COPPER))
        val bundle = assertNotNull(router.bundle)
        val from = bundle.start
        val ways = listOf(Point(0, 4_000_000), Point(4_000_000, 0), Point(0, -4_000_000), Point(-4_000_000, 0))
        val to = ways.map { from + it }.first { router.move(it) && (checkNotNull(router.end) - from).length > 3_000_000 }
        assertTrue(router.fix(to, isLast = true))
        val before = router.board
        val after = router.commit()
        assertTrue(after.items.size > before.items.size)
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
    }

    @Test
    fun aDragGoesOnInTheOtherMode() {
        val router = router("simple", RouteMode.SHOVE)
        val footprint = router.parts().maxBy { it.pads.size }
        val to = footprint.item.at + Point(150_000, 50_000)
        assertNull(router.startDrag(footprint.item.at, listOf(footprint)))
        assertTrue(router.move(to))
        val pushed = checkNotNull(router.changes()).added.map { it.toString() }.size
        router.settings = router.settings.withPush(false)
        assertTrue(router.isRouting)
        router.settings = router.settings.withPush(true)
        assertEquals(pushed, checkNotNull(router.changes()).added.size)
        assertTrue(router.fix(to, isLast = true))
        assertEquals(to, router.commit().all<Footprint>().single { it.id == footprint.item.id }.at)
    }

    @Test
    fun aMoveTellsHowFarItIs() {
        for (mode in listOf(RouteMode.SHOVE, RouteMode.WALK_AROUND)) {
            val router = router("simple", mode)
            val start = Point(167_820_000, 92_710_000)
            val item = router.at(start).firstOrNull { it is Solid && it.isRoutable }
            assertNull(router.startTrack(start, item, Layer.FRONT_COPPER, router.sizes(SizeChoices(), item, Layer.FRONT_COPPER, start)))
            val told = ArrayList<Double>()
            router.progress = Progress { told += it }
            router.move(Point(165_600_000, 109_900_000))
            assertEquals(1.0, told.last())
            assertEquals(told.sorted(), told)
            assertTrue(told.size > 2, "$mode $told")
            told.clear()
            router.stopSign = StopSign { true }
            router.move(start)
            assertFalse(1.0 in told)
        }
    }

    @Test
    fun thePadsOfAPartAreLedToVias() {
        val router = router("simple", RouteMode.SHOVE)
        val part = router.parts().maxBy { it.pads.size }
        val count = router.board.all<Via>().count()
        val done = router.fanOut(listOf(part))
        val vias = router.board.all<Via>().count() - count
        assertEquals(router.board, done.board)
        assertTrue(vias > 0)
        val (now, fresh) = router.told()
        assertEquals(fresh, now)
        // What has a via needs no other.
        assertEquals(done.noRoom.size, router.fanOut(listOf(router.parts().single { it.item.id == part.item.id })).noRoom.size)
        assertEquals(vias, router.board.all<Via>().count() - count)
    }
}
