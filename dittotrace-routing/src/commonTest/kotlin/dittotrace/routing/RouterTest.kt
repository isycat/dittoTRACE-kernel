package dittotrace.routing

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.moved
import dittotrace.board.project.openBoard
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouterTest {
    private val folder = "qa/data/pcbnew/pns_regressions"

    private fun router(board: String, mode: RouteMode): Router {
        val opened = assertNotNull(
            openBoard("$folder/boards/$board.kicad_pcb", StillWorld) { if (it.endsWith(".kicad_pcb")) kicadFile(it) else null },
        )
        return Router(opened.rules, RoutingSettings(mode, usesSmartPads = false), Random(1))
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
}
