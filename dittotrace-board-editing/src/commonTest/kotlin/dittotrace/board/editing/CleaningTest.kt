package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.BoardShape
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.files.readBoard
import dittotrace.board.files.readFootprint
import dittotrace.board.find
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.box
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MM = 1_000_000

class CleaningTest {
    private val random = Random(1)

    private fun newId() = Uuid.random(random)

    private fun at(x: Int, y: Int) = Point(x * MM, y * MM)

    private fun track(from: Point, to: Point, net: Int = 0, width: Int = MM / 5) =
        TrackSegment(newId(), from, to, width, Layer.FRONT_COPPER, net)

    private fun via(at: Point, first: Layer = Layer.FRONT_COPPER, last: Layer = Layer.BACK_COPPER) =
        Via(newId(), at, PadStack(PadShape(size = at(1, 1)), Drill(Point(MM / 2, MM / 2))), first = first, last = last)

    private fun board(vararg items: BoardItem): Board {
        val nets = Board().nets.edited {
            named("a")
            named("b")
        }
        return Board(nets = nets, layers = BoardLayers(LayerSet.copper(4) + Layer.FRONT_SILK)).edited { items.forEach(::add) }
    }

    private fun Board.cleaned(cleaning: TrackCleaning) = Connectivity.of(this).cleaned(cleaning).let { (now, done) -> now.board to done }

    private fun kicadBoard(name: String) = readBoard(kicadFile("qa/data/pcbnew/$name.kicad_pcb")).value

    @Test
    fun boardsOfUsersAreCleaned() {
        fun kinds(name: String, cleaning: TrackCleaning) = kicadBoard(name).cleaned(cleaning).second.groupingBy { it.kind }.eachCount()
        assertEquals(mapOf(Cleaned.Kind.LOOSE_TRACK to 9), kinds("issue2904", TrackCleaning(looseTracks = true)))
        assertEquals(mapOf(Cleaned.Kind.TRACK_IN_PAD to 114), kinds("issue5093", TrackCleaning(tracksInPads = true)))
        assertEquals(mapOf(Cleaned.Kind.LOOSE_VIA to 25), kinds("issue7004", TrackCleaning(vias = true, looseVias = true)))
        assertEquals(emptyMap(), kinds("issue10916", TrackCleaning(merges = true)))
        assertEquals(mapOf(Cleaned.Kind.MERGED_TRACKS to 2), kinds("issue19574", TrackCleaning(merges = true)))
    }

    @Test
    fun cleaningLeavesNothingToClean() {
        val all = TrackCleaning(shorts = true, vias = true, merges = true, looseTracks = true, looseVias = true, tracksInPads = true)
        val before = kicadBoard("issue8883")
        val (after, done) = before.cleaned(all)
        assertTrue(done.size in 78..82, "${done.size}")
        assertEquals(before.items.size - done.size, after.items.size)
        assertEquals(emptyList(), after.cleaned(all).second)
        assertEquals(Connectivity.of(before).gapCount, Connectivity.of(after).gapCount)
    }

    @Test
    fun linesInLineBecomeOne() {
        val branch = track(at(10, 0), at(10, 5), width = MM / 4)
        val parts =
            arrayOf(
                track(at(0, 0), at(4, 0)),
                track(at(10, 0), at(4, 0)),
                track(at(10, 0), at(12, 0)),
                branch,
                track(at(12, 0), at(20, 0)),
            )
        val (now, done) = board(*parts).cleaned(TrackCleaning(merges = true))
        assertEquals(List(2) { Cleaned.Kind.MERGED_TRACKS }, done.map { it.kind })
        assertEquals(
            setOf(at(0, 0) to at(10, 0), at(10, 0) to at(20, 0), at(10, 0) to at(10, 5)),
            now.all<TrackSegment>().map {
                it.start to
                    it.end
            }.toSet(),
        )
        val some = board(*parts).cleaned(TrackCleaning(merges = true, only = setOf(0, 2, 3, 4)))
        assertEquals(listOf(Cleaned(Cleaned.Kind.MERGED_TRACKS, listOf(2, 4))), some.second)
    }

    @Test
    fun twinsAndPointsGo() {
        val twin = track(at(0, 0), at(5, 0))
        val board = board(
            twin.copy(id = newId(), isLocked = true),
            twin,
            twin.copy(id = newId(), start = at(5, 0), end = at(0, 0)),
            track(at(9, 9), at(9, 9)),
            via(at(0, 0)),
            via(at(0, 0)),
            via(at(0, 0), last = Layer.IN_1),
        )
        val (now, done) = board.cleaned(TrackCleaning(vias = true, merges = true))
        assertEquals(listOf(0, 5, 6), listOf(0, 5, 6).filter { it in now.items })
        assertEquals(3, now.items.size)
        val kinds = listOf(
            Cleaned.Kind.REDUNDANT_VIA,
            Cleaned.Kind.POINT_TRACK,
            Cleaned.Kind.DUPLICATE_TRACK,
            Cleaned.Kind.DUPLICATE_TRACK,
        )
        assertEquals(kinds, done.map { it.kind })
    }

    @Test
    fun shortsGo() {
        val board = board(track(at(0, 0), at(5, 0), 1), track(at(5, 0), at(9, 0), 2), track(at(20, 0), at(25, 0), 1))
        val (now, done) = board.cleaned(TrackCleaning(shorts = true))
        assertEquals(listOf(listOf(0, 1), listOf(1, 0)), done.map { it.items })
        assertEquals(1, now.items.size)
    }

    @Test
    fun viasOfAStackStayBeforeAnythingIsRoutedToThem() {
        val vias = listOf(via(at(9, 9), last = Layer.IN_1), via(at(9, 9), Layer.IN_1, Layer.inner(2)))
        val stack = Generator(newId(), Generator.VIA_STACK, "", Layer.FRONT_COPPER, emptyMap(), members = vias.map { it.id })
        val loose = TrackCleaning(looseVias = true)
        assertEquals(emptyList(), board(vias[0], vias[1], stack).cleaned(loose).second)
        assertEquals(2, board(vias[0], vias[1]).cleaned(loose).second.size)
    }

    private fun shape(figure: Figure) = BoardShape(newId(), Graphic(figure, Stroke(MM / 10)), Layer.FRONT_SILK)

    private fun line(from: Point, to: Point) = shape(Figure.Segment(from, to))

    @Test
    fun shapesDrawnTwiceGo() {
        val near = Point(5 * MM + 300, 0)
        val items = arrayOf(line(at(0, 0), at(5, 0)), line(near, at(0, 0)), line(at(3, 3), at(3, 3)), line(at(0, 0), at(5, 1)))
        val circles =
            arrayOf(
                shape(Figure.Circle(at(0, 0), at(1, 0))),
                shape(Figure.Circle(at(0, 0), at(0, 1))),
                shape(Figure.Circle(at(0, 0), at(2, 0))),
            )
        val (now, done) = board(*items, *circles).withoutUselessShapes()
        assertEquals(listOf(listOf(2), listOf(1, 0), listOf(5, 4)), done.map { it.items })
        assertEquals(4, now.items.size)
        assertEquals(emptyList(), now.withoutUselessShapes().second)
    }

    @Test
    fun fourSidesBecomeARectangle() {
        val sides = arrayOf(line(at(0, 0), at(4, 0)), line(at(4, 3), at(4, 0)), line(at(0, 3), at(4, 3)), line(at(0, 0), at(0, 3)))
        val (now, done) = board(*sides, line(at(0, 0), at(0, 5))).withRectanglesMerged(random)
        assertEquals(1, done.size)
        assertEquals(Figure.Rectangle(at(0, 0), at(4, 3)), now.all<BoardShape>().last().figure)
        assertEquals(2, now.items.size)
    }

    @Test
    fun padsComeBackAsTheyWere() {
        val file = kicadFile("qa/data/pcbnew/issue26015/Untitled.kicad_mod")
        val footprint = readFootprint(file).value
        val apart = footprint.withPadExploded(0, random)
        val body = apart.drawings.last() as BoardShape
        assertTrue(body.figure is Figure.Polygon)
        assertEquals(PadShape.Kind.CIRCLE, apart.pads[0].stack.main.kind)
        val (back, taken) = apart.withPadRecombined(0, footprint.pads[0].stack)
        assertEquals(listOf(body.id), taken)
        assertEquals(footprint, back)
        val middle = body.figure.box().center
        // Once something is drawn on it, it is a pad of its own shape.
        val drawn = apart.copy(
            drawings =
            apart.drawings + body.copy(id = newId(), graphic = Graphic(Figure.Segment(middle, middle + at(3, 0)), Stroke(MM))),
        )
        val custom = drawn.withPadRecombined(0, footprint.pads[0].stack).first
        assertEquals(PadShape.Kind.CUSTOM, custom.pads[0].stack.main.kind)
        assertEquals(2, custom.pads[0].stack.main.primitives.size)
        assertEquals(custom, custom.withPadExploded(0, random).withPadRecombined(0).first)
        assertEquals(setOf(custom.pads[0].id), drawn.withPadsRecombined().second.keys)
    }
}
