package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 1_000_000

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

class ConversionsTest {
    private val random = Random(1)
    private val here = Conversion(Layer.EDGE_CUTS)

    private fun newId() = Uuid.random(random)

    private fun at(x: Int, y: Int) = Point(x * MM, y * MM)

    private fun shape(figure: Figure, width: Int = MM / 10) = BoardShape(newId(), Graphic(figure, Stroke(width)), Layer.FRONT_COPPER)

    private fun line(from: Point, to: Point, width: Int = MM / 10) = shape(Figure.Segment(from, to), width)

    private fun track(from: Point, to: Point) = TrackSegment(newId(), from, to, MM / 5, Layer.FRONT_COPPER, 0)

    private fun view(vararg items: BoardItem) = BoardView(BoardTexts(Board().edited { items.forEach(::add) }, StillWorld))

    private fun BoardView.all() = board.items.let { items ->
        ArrayList<Int>().also { all -> items.forEach { handle, _ -> all.add(handle) } }
    }

    private fun near(expected: Double, value: Double) = assertTrue(abs(expected - value) < expected / 1000, "$value is not $expected")

    private val hook = line(at(20, 20), at(30, 30))

    @Test
    fun curvesAndLinesCloseToOneArea() {
        val view = view(
            shape(Figure.Bezier(at(0, 0), at(3, -4), at(7, -4), at(10, 0))),
            line(at(10, 10), at(10, 0)),
            shape(Figure.Bezier(at(10, 10), at(7, 14), at(3, 14), at(0, 10))),
            shape(Figure.Arc.through(at(0, 0), at(-5, 5), at(0, 10))),
            hook,
        )
        val made = view.areasOf(view.all(), AreaKind.Within)
        assertEquals(setOf(0, 1, 2, 3), made.used)
        val outline = made.areas.single().outline
        assertTrue(outline.isClosed)
        assertEquals(1, outline.arcs.size)
        near((100 + 2 * 20.4 + PI * 25 / 2) * MM * MM, abs(outline.area))
        val board = assertNotNull(view.withPolygonsFrom(view.all(), AreaKind.Within, here, random))
        assertEquals(listOf(hook), board.all<BoardShape>().filter { it.figure !is Figure.Polygon })
        assertEquals(Fill.Kind.OUTLINE, board.all<BoardShape>().last().graphic.fill.kind)
        assertNull(view.withPolygonsFrom(listOf(4), AreaKind.Within, here, random))
    }

    @Test
    fun closedShapesGiveTheirAreas() {
        val view = view(
            shape(Figure.Circle(at(0, 0), at(5, 0)), MM),
            shape(Figure.Rectangle(at(10, 0), at(14, 4))),
            Pad(newId(), "1", Pad.Kind.SURFACE, at(20, 0), PadStack(PadShape()), LayerSet.of(Layer.FRONT_COPPER)),
        )
        val made = view.areasOf(view.all(), AreaKind.Within)
        assertEquals(setOf(0, 1, 2), made.used)
        val areas = made.areas.map { abs(it.outline.area) / MM / MM }
        near(PI * 25, areas.max())
        assertTrue(areas.any { it == 16.0 })
        val board = assertNotNull(
            view.withPolygonsFrom(listOf(0), AreaKind.Within, here.copy(keepsOriginals = true), random, width = null),
        )
        val polygon = board.all<BoardShape>().last()
        assertEquals(MM, polygon.graphic.stroke.width)
        assertEquals(Fill.Kind.NONE, polygon.graphic.fill.kind)
        assertEquals(4, board.items.size)
    }

    @Test
    fun coveredAreasHaveAGapAround() {
        val view =
            view(track(at(0, 0), at(10, 0)), track(at(10, 0), at(10, 10)), Via(newId(), at(0, 0), PadStack(PadShape(size = at(2, 2)))))
        val tight = view.areasOf(view.all(), AreaKind.Covered()).areas.single().outline.box
        assertTrue((tight.origin - at(-1, -1)).length < 10_000, "${tight.origin}")
        val wide = view.areasOf(view.all(), AreaKind.Covered(MM)).areas.single().outline.box
        assertTrue((wide.origin - at(-2, -2)).length < 10_000, "${wide.origin}")
        val lined = assertNotNull(view.withPolygonsFrom(view.all(), AreaKind.Covered(MM), here, random, width = MM))
        val figure = lined.all<BoardShape>().single().figure as Figure.Polygon
        assertTrue(abs(figure.line.box.left + 2.5 * MM) < 10_000)
    }

    @Test
    fun zonesAreMadeLikeAModel() {
        val view = view(shape(Figure.Rectangle(at(0, 0), at(4, 4)), 0), shape(Figure.Rectangle(at(8, 0), at(9, 4)), 0))
        val model = Zone(newId(), null, LayerSet.of(Layer.BACK_COPPER), name = "made")
        val zones = assertNotNull(view.withZonesFrom(view.all(), AreaKind.Within, here, model, random)).all<Zone>()
        assertEquals(listOf("made", "made"), zones.map { it.name })
        assertEquals(2, zones.map { it.id }.toSet().size)
        assertEquals(4, zones[0].outline?.outline?.size)
    }

    @Test
    fun outlinesBecomeLinesOrTracks() {
        val rounded = shape(Figure.Rectangle(at(0, 0), at(4, 4), MM))
        val hole = Polyline(mutableListOf(at(11, 1), at(12, 1), at(12, 2)), true)
        val outline = Polygon(mutableListOf(Polyline(mutableListOf(at(10, 0), at(14, 0), at(14, 4)), true), hole))
        val zone = Zone(newId(), outline, LayerSet.of(Layer.FRONT_COPPER), net = 0)
        val board = view(rounded, zone, hook).board
        val shapes = board.withLinesFrom(listOf(0, 1), LineKind.SHAPES, here, random, MM).all<BoardShape>()
        assertEquals(4 to 11, shapes.count { it.figure is Figure.Arc } to shapes.count { it.figure is Figure.Segment })
        val copper = Conversion(Layer.BACK_COPPER, keepsOriginals = true)
        val tracks = board.withLinesFrom(listOf(0, 1, 2), LineKind.TRACKS, copper, random, MM)
        assertEquals(4 to 11, tracks.all<TrackArc>().size to tracks.all<TrackSegment>().size)
        assertEquals(setOf(MM / 10, zone.style.minWidth), tracks.all<TrackSegment>().map { it.width }.toSet())
        assertEquals(3, tracks.items.size - 15)
    }

    @Test
    fun arcsAreMadeBesideLines() {
        val board = view(track(at(0, 0), at(10, 0)), line(at(0, 0), at(0, 10)), hook).board
        val arc = assertNotNull(board.withArcFrom(0, random)).all<TrackArc>().single()
        assertEquals(MM, abs(arc.mid.y))
        assertEquals(at(0, 0) to at(10, 0), arc.start to arc.end)
        val shape = assertNotNull(board.withArcFrom(1, random)).all<BoardShape>().last()
        assertTrue(shape.figure is Figure.Arc)
        val back = assertNotNull(Board().edited { add(arc) }.withArcFrom(0, random)).all<BoardShape>().single()
        assertEquals(arc.mid, (back.figure as Figure.Arc).mid)
        assertNull(view(Via(newId(), at(0, 0), PadStack(PadShape()))).board.withArcFrom(0, random))
    }
}
