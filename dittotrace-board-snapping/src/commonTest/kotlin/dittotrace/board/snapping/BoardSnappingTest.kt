package dittotrace.board.snapping

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.ItemKey
import dittotrace.board.LocalGrid
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.snapping.DragOrigin
import dittotrace.snapping.OwnShape
import dittotrace.snapping.SnapAngles
import dittotrace.snapping.SnapId
import dittotrace.snapping.SnapLines
import dittotrace.snapping.SnapPlace
import dittotrace.snapping.SnapResolver
import dittotrace.snapping.SnapResult
import dittotrace.snapping.SnapSource
import dittotrace.snapping.SnapTrial
import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BoardSnappingTest {
    private val bench = Bench()
    private val cursor = at(140, 160)
    private val anchor = at(141, 159)
    private val gridded get() = SnapQuery(cursor, bench.range, bench.grid)
    private val free get() = SnapQuery(cursor, bench.free)

    private fun snapping(targets: SnapTargets = SnapTargets(), vararg moving: BoardItem) =
        BoardSnapping(bench.view(), moving.map(bench::key), targets)

    private fun BoardSnap.ids() = items.map { it.item.id }

    @Test
    fun withNothingToSnapToTheGridCounts() {
        bench.track(anchor, at(400, 159))
        val snapping = snapping(SnapTargets.NONE)
        assertEquals(at(100, 200), snapping.snap(gridded).at)
        val snap = snapping.snap(free)
        assertEquals(cursor to emptyList(), snap.at to snap.items)
    }

    @Test
    fun anglesGoWithTheGrid() {
        val query = SnapQuery(at(700, 300), bench.range, bench.grid, SnapAngles(Point.ZERO, 45.0))
        assertEquals(at(500, 500), snapping().snap(query).at)
        assertEquals(at(510, 510), snapping().snap(query.copy(at = at(700, 320), grid = null)).at)
    }

    @Test
    fun theEndOfATrackGoesBeforeTheGridAndGuides() {
        val lined = gridded.copy(lines = SnapLines(at(0, 160), listOf(Point(1, 0))))
        assertEquals(at(100, 160), snapping().snap(lined).at)
        val track = bench.track(anchor, at(400, 159))
        for (query in listOf(gridded, lined)) {
            val snap = snapping().snap(query)
            assertEquals(Triple(anchor, listOf(track.id), 1), Triple(snap.at, snap.ids(), snap.result.accepted.size))
            assertEquals(SnapId.Kind.ANCHOR, snap.result.accepted.single().kind)
        }
    }

    @Test
    fun aSlantedGuideNeedsNoGrid() = assertEquals(
        Point(1_405_000, 1_405_000),
        snapping().snap(SnapQuery(at(140, 141), bench.free, lines = SnapLines(Point.ZERO, listOf(Point(1, 1))))).at,
    )

    @Test
    fun whatWasSnappedToIsLetGoOfFartherOff() {
        val end = at(200, 200)
        val track = bench.track(end, at(-200, 200))
        val snapping = snapping()
        val first = snapping.snap(gridded.copy(at = end))
        assertEquals(listOf(track.id), first.ids())
        fun moved(by: Int, before: BoardSnap?) = snapping.snap(gridded.copy(at = end + Point(by, 0)), before)
        val inside = moved(bench.range.release - 1, first)
        assertEquals(end to listOf(track.id), inside.at to inside.ids())
        assertEquals(emptyList(), moved(bench.range.release - 1, null).ids())
        assertEquals(emptyList(), moved(bench.range.release + 1, first).ids())
    }

    @Test
    fun somePointsAreLeftAlone() {
        bench.track(anchor, at(400, 159))
        val snap = snapping().snap(gridded.copy(except = setOf(anchor)))
        assertEquals(at(100, 200) to emptyList(), snap.at to snap.items)
    }

    @Test
    fun linesAreMetOnTheGrid() {
        bench.track(at(0, 150), at(400, 150))
        val query = gridded.copy(at = at(140, 151))
        assertEquals(at(100, 150), snapping().snap(query).at)
        assertEquals(at(140, 150), snapping().snap(query.copy(grid = null)).at)
        assertEquals(at(100, 200), snapping(SnapTargets(curves = false)).snap(query).at)
    }

    @Test
    fun whatIsSnappedToCanBeChosen() {
        val pad = bench.footprint(listOf(anchor), layer = Layer.BACK_COPPER, at = at(341, 359)).pads.single()
        val front = LayerSet.of(Layer.FRONT_COPPER)
        fun check(item: BoardItem, without: SnapTargets) {
            for (targets in listOf(
                without,
                SnapTargets(layers = front),
            )) {
                assertEquals(at(100, 200), snapping(targets).snap(gridded).at, "$targets")
            }
            val snap = snapping().snap(gridded)
            assertEquals(anchor to listOf(item.id), snap.at to snap.ids())
        }
        check(pad, SnapTargets(pads = false))
        bench.board = Bench().board
        val track = bench.track(anchor, at(400, 159), Layer.BACK_COPPER)
        check(track, SnapTargets(tracks = false))
        bench.board = Bench().board
        check(bench.line(anchor, at(400, 159), Layer.BACK_SILK), SnapTargets(graphics = false))
        bench.board = Bench().board
        val area = PolygonSet(Box(anchor.x, anchor.y - MM, anchor.x + MM, anchor.y)).polygons.single()
        check(bench.put(Zone(bench.nextId(), area, LayerSet.of(Layer.BACK_COPPER))), SnapTargets(graphics = false))
    }

    @Test
    fun itemsLineUpHoweverFarApart() {
        val moving = bench.line(at(200, 200), at(300, 200))
        bench.line(at(200, 4000), at(300, 4000))
        val snapping = snapping(SnapTargets(layout = true), moving)
        val snap = snapping.snap(gridded.copy(at = at(200, 200), grip = DragOrigin(at(200, 200))))
        assertTrue(snap.result.accepted.any { it.kind == SnapId.Kind.BOUNDS_X })
        assertTrue(snap.result.guides.any { abs(it.end.y - it.start.y) > 30 * MM })
        val seen = snapping(SnapTargets(layout = true, area = Box(0, 0, 10 * MM, 10 * MM)), moving)
        assertEquals(emptyList(), seen.snap(gridded.copy(at = at(200, 200), grip = DragOrigin(at(200, 200)))).result.guides)
    }

    private fun gapsAt(moving: BoardItem, at: Point, targets: SnapTargets): Boolean {
        val snap = snapping(targets, moving).snap(gridded.copy(at = at, grip = DragOrigin(at)))
        return snap.result.accepted.any { it.kind == SnapId.Kind.COPIED_GAP_X || it.kind == SnapId.Kind.EQUAL_GAP_X }
    }

    @Test
    fun itemsAreSpacedEvenly() {
        bench.line(at(200, 200), at(300, 300))
        bench.line(at(1200, 200), at(1300, 300))
        assertTrue(gapsAt(bench.line(at(2200, 200), at(2300, 300)), at(2200, 200), SnapTargets(layout = true)))
    }

    @Test
    fun padsAreSpacedOnlyInsideFootprints() {
        val places = listOf(at(200, 200), at(1200, 200), at(2200, 200))
        val footprint = bench.footprint(places)
        val moving = ItemKey(bench.key(footprint).handle, ItemKey.Part.PAD, 2)
        for (isInside in listOf(true, false)) {
            val snapping = BoardSnapping(bench.view(), listOf(moving), SnapTargets(layout = true, insideFootprints = isInside))
            val snap = snapping.snap(gridded.copy(at = places[2], grip = DragOrigin(places[2])))
            assertEquals(isInside, snap.result.accepted.any { it.kind == SnapId.Kind.COPIED_GAP_X || it.kind == SnapId.Kind.EQUAL_GAP_X })
        }
    }

    @Test
    fun aDraggedPadDoesNotLineUpWithWhereItWas() {
        val origin = at(1200, 900)
        val footprint = bench.footprint(listOf(at(200, 200), origin))
        val snapping =
            BoardSnapping(bench.view(), listOf(ItemKey(bench.key(footprint).handle, ItemKey.Part.PAD, 1)), SnapTargets(layout = true))
        val grip = snapping.dragOrigin(origin, bench.free.scale.toInt())
        assertEquals(DragOrigin(origin, SnapSource.Held.Anchor), grip)
        assertNotEquals(origin.y, snapping.snap(SnapQuery(at(3000, 910), bench.free, grip = grip)).at.y)
    }

    @Test
    fun whatCannotBeReachedGivesWayToTheNext() {
        val ends = anchor to at(142, 158)
        val moving = bench.line(ends.first, ends.second)
        val trial = SnapTrial { from, candidates ->
            val place = candidates.lastOrNull()?.place
            if (place == SnapPlace.At(ends.first)) {
                SnapResult(
                    SnapResult.Status.IMPOSSIBLE,
                    from,
                )
            } else {
                SnapResolver.FREELY(from, candidates)
            }
        }
        val own = OwnShape(moving.id, points = ends.toList())
        assertEquals(ends.second, snapping(SnapTargets(), moving).snap(gridded.copy(own = own), trial = trial).at)
        assertEquals(ends.first, snapping(SnapTargets(), moving).snap(gridded.copy(own = own)).at)
    }

    @Test
    fun itemsWithACommonPointAreSnappedToTogether() {
        val tracks = List(8) { bench.track(anchor, at(400, 300 + it * 100)) }
        val snap = snapping().snap(free)
        assertEquals(anchor to tracks.map { it.id }.toSet(), snap.at to snap.ids().toSet())
        assertEquals(1, snap.result.accepted.size)
        assertEquals(tracks[5].id, snapping().snap(free.copy(at = anchor + Point(25_900, 64_100))).ids().first())
    }

    @Test
    fun theInsideOfARectangleIsFree() {
        bench.put(BoardShape(bench.nextId(), Graphic(Figure.Rectangle(Point.ZERO, at(4000, 4000)), Stroke(100_000)), Layer.EDGE_CUTS))
        assertEquals(at(1200, 3100), snapping().snap(SnapQuery(at(1200, 3100), bench.free)).at)
    }

    @Test
    fun aChainOfSegmentsLeavesTheGuideOfTheLast() {
        val start = at(15_200, 10_200)
        val previous = bench.line(at(14_000, 10_200), start)
        val snapping = snapping()
        var snap = snapping.snap(SnapQuery(start, bench.free))
        assertEquals(listOf(previous.id), snap.ids())
        var lines = SnapLines(start)
        val way = Point(bench.free.near * 3, bench.free.release + bench.free.near / 10)
        for (step in 1..12) {
            snap =
                snapping.snap(
                    SnapQuery(start + way * step / 12, bench.free, lines = lines, extended = snap.items, except = setOf(start)),
                    snap,
                )
            lines = lines.after(snap.at).copy(origin = start)
        }
        assertEquals(start + way, snap.at)
    }

    @Test
    fun anAngleIsHeldOnlyWhileItsOriginStays() {
        val snapping = snapping(SnapTargets.NONE)
        val angles = SnapAngles(Point.ZERO, 45.0)
        val first = snapping.snap(SnapQuery(at(500, 190), bench.free, angles = angles))
        val beyond = SnapQuery(at(500, 212), bench.free, angles = angles)
        assertEquals(at(500, 0), first.at)
        assertEquals(at(500, 0), snapping.snap(beyond, first).at)
        assertNotEquals(at(500, 0), snapping.snap(beyond).at)
        val shifted = beyond.copy(at = beyond.at + at(1, 1), angles = SnapAngles(at(1, 1), 45.0))
        assertEquals(snapping.snap(shifted).at, snapping.snap(shifted, first).at)
    }

    @Test
    fun extensionsGoWithTheirItem() {
        val board = readBoard(kicadFile("qa/data/common/git/mdw_ctrl_board/ctrl-board.kicad_pcb")).value
        val edge = bench.put(board.all<BoardShape>().first { it.figure == Figure.Segment(at(7366, 4064), at(17_399, 4064)) })
        val query = SnapQuery(at(18_000, 4069), bench.free)
        val before = snapping().snap(SnapQuery(at(17_399, 4064), bench.free))
        assertTrue(edge.id in before.ids())
        val extended = query.copy(extended = before.items)
        assertEquals(query.at, snapping().snap(query).at)
        assertEquals(at(18_000, 4064), snapping().snap(extended).at)
        bench.board = bench.board.edited { remove(bench.key(edge).handle) }
        assertEquals(query.at, snapping().snap(extended, before).at)
    }

    @Test
    fun whatLeavesAFootprintIsNotHeld() {
        val footprint = bench.footprint(listOf(at(200, 200), at(600, 200)), at = at(1000, 1000))
        val query = SnapQuery(at(200, 200), bench.free)
        val before = snapping().snap(query)
        assertEquals(listOf(footprint.pads[0].id), before.ids())
        bench.board = bench.board.edited { set(bench.key(footprint).handle, footprint.copy(pads = footprint.pads.drop(1))) }
        assertEquals(emptyList(), snapping().snap(query, before).ids())
    }

    @Test
    fun aLocalGridGoesBeforeTheUsualOne() {
        val grid = LocalGrid(bench.nextId(), at(1000, 1000), LocalGrid.Square(at(100, 100), at(30, 30)))
        bench.put(grid)
        fun snapped(at: Point) = snapping().snap(SnapQuery(at, bench.range, bench.grid)).at
        assertEquals(at(1030, 1060), snapped(at(1035, 1051)))
        assertEquals(at(1090, 1030), snapped(at(1115, 1031)))
        assertEquals(at(1500, 1500), snapped(at(1490, 1490)))
    }

    @Test
    fun theNearestCornerOrOriginIsDragged() {
        val line = bench.line(at(0, 0), at(1000, 0))
        val snapping = snapping(SnapTargets(), line)
        assertEquals(DragOrigin(at(1000, 0), SnapSource.Held.Bounds(2, 1)), snapping.dragOrigin(at(900, 50), MM))
        assertEquals(at(500, 0), snapping.dragOrigin(at(600, 50), MM).at)
        assertEquals(DragOrigin(cursor), snapping().dragOrigin(cursor, MM))
    }

    @Test
    fun aPadIsFoundUnderTheCursor() {
        bench.footprint(listOf(at(200, 200), at(600, 200)))
        assertEquals(at(600, 200), snapping().padAt(at(620, 210)))
        assertEquals(at(400, 200), snapping().padAt(at(400, 200)))
    }

    @Test
    fun crossingsOfItemsAreSnappedTo() {
        bench.track(at(0, 0), at(1000, 1000))
        bench.line(at(0, 1000), at(1000, 0))
        val snap = snapping().snap(SnapQuery(at(505, 510), bench.free))
        assertEquals(at(500, 500), snap.at)
        assertEquals(Segment(at(0, 0), at(1000, 1000)).center, snap.at)
    }
}
