package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.area
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Transform
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.math.PI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 1_000_000

/** Shapes made of others: merged into one, or drawn around them. */
class ShapeAreasTest {
    private val random = Random(1)

    private fun shape(figure: Figure) = BoardShape(Uuid.random(random), Graphic(figure, Stroke(MM / 10)), Layer.FRONT_SILK)

    private fun square(at: Int, size: Int) = shape(Figure.Rectangle(Point(at * MM, at * MM), Point((at + size) * MM, (at + size) * MM)))

    private fun circle(x: Int, radius: Int) = shape(Figure.Circle(Point(x * MM, 0), radius * MM))

    private fun board(vararg shapes: BoardShape) = Board().edited { shapes.forEach { add(it) } }

    private fun Board.areas() = all<BoardShape>().map { PolygonSet((it.figure as Figure.Polygon).line).area / MM / MM }

    private fun merged(merging: Merging, vararg shapes: BoardShape) =
        assertNotNull(board(*shapes).withMerged(shapes.indices.toList(), merging, random))

    @Test
    fun areasAreMerged() {
        val squares = arrayOf(square(0, 4), square(2, 4))
        assertEquals(listOf(28.0), merged(Merging.UNION, *squares).board.areas())
        assertEquals(listOf(12.0), merged(Merging.DIFFERENCE, *squares).board.areas())
        assertEquals(listOf(4.0), merged(Merging.INTERSECTION, *squares).board.areas())
        val apart = merged(Merging.UNION, square(0, 1), square(5, 2))
        assertEquals(listOf(1.0, 4.0), apart.board.areas().sorted())
        assertEquals(PI * 4, merged(Merging.UNION, circle(0, 2), square(0, 1)).board.areas().single(), 0.05)
        val holed = merged(Merging.DIFFERENCE, circle(5, 5), shape(Figure.Rectangle(Point(4 * MM, -MM), Point(6 * MM, MM))))
        assertEquals(PI * 25 - 4, holed.board.areas().single(), 0.15)
        assertNull(board(squares[0]).withMerged(listOf(0), Merging.UNION))
        val style = merged(Merging.UNION, *squares).board.all<BoardShape>().single()
        assertEquals(MM / 10 to Layer.FRONT_SILK, style.graphic.stroke.width to style.layer)
    }

    @Test
    fun whatHasNothingInCommonIsLeftOut() {
        val change = merged(Merging.INTERSECTION, square(0, 4), square(10, 1), square(3, 4))
        assertEquals(1 to 1, change.done to change.failed)
        assertEquals(2, change.board.all<BoardShape>().size)
    }

    @Test
    fun theLargestIsCutWhereNothingIsLeftOfTheFirst() {
        assertEquals(listOf(12.0), merged(Merging.DIFFERENCE, square(1, 2), square(0, 4)).board.areas())
    }

    private fun Board.outset(outset: Outset, keys: List<ItemKey> = listOf(ItemKey(0))) = withOutset(keys, outset, random)

    private fun around(shape: BoardShape, outset: Outset): List<Figure> =
        board(shape).outset(outset).board.all<BoardShape>().drop(1).map { it.figure }

    private fun box(figures: List<Figure>) = figures.fold(Box.EMPTY) { box, figure -> box.merged(figure.box()) }

    @Test
    fun linesGoAroundShapes() {
        assertEquals(listOf(Figure.Circle(Point.ZERO, 3 * MM)), around(circle(0, 2), Outset(MM)))
        val square = Box(-3 * MM, -3 * MM, 3 * MM, 3 * MM)
        assertEquals(listOf(Figure.Rectangle(square.origin, square.end)), around(circle(0, 2), Outset(MM, hasRoundCorners = false)))
        val round = around(square(0, 4), Outset(MM))
        assertEquals(4 to 4, round.count { it is Figure.Arc } to round.count { it is Figure.Segment })
        assertEquals(Box(-MM, -MM, 5 * MM, 5 * MM), box(round))
        val line = shape(Figure.Segment(Point.ZERO, Point(4 * MM, 0)))
        assertEquals(Box(-MM, -MM, 5 * MM, MM), box(around(line, Outset(MM))))
        assertEquals(Box(-MM, -MM, 5 * MM, MM), box(around(line, Outset(MM, hasRoundCorners = false))))
        val arc = shape(Figure.Arc.about(Point.ZERO, Point(4 * MM, 0), Point(-4 * MM, 0)))
        val lines = around(arc, Outset(MM))
        assertEquals(listOf(MM, MM, 3 * MM, 5 * MM), lines.map { (it as Figure.Arc).radius }.sorted())
    }

    @Test
    fun linesGoInsideShapesThatAreLargeEnough() {
        assertEquals(listOf(Figure.Rectangle(Point(MM, MM), Point(3 * MM, 3 * MM))), around(square(0, 4), Outset(-MM)))
        assertEquals(listOf(Figure.Circle(Point.ZERO, MM)), around(circle(0, 2), Outset(-MM)))
        for (shape in listOf(square(0, 1), circle(0, 1), shape(Figure.Segment(Point.ZERO, Point(MM, 0))))) {
            assertEquals(0 to 1, board(shape).outset(Outset(-MM)).let { it.done to it.failed })
        }
    }

    @Test
    fun linesTakeTheStyleAskedFor() {
        val outset = Outset(MM / 3, hasRoundCorners = false, Layer.FRONT_COURTYARD, width = MM / 20, grid = MM / 2, replacesShapes = true)
        val shape = board(square(0, 4)).outset(outset).board.all<BoardShape>().single()
        assertEquals(Layer.FRONT_COURTYARD to MM / 20, shape.layer to shape.graphic.stroke.width)
        assertEquals(Figure.Rectangle(Point(-MM / 2, -MM / 2), Point(9 * MM / 2, 9 * MM / 2)), shape.figure)
    }

    @Test
    fun linesGoAroundPads() {
        fun pad(kind: PadShape.Kind, x: Int) = Pad(
            Uuid.random(random),
            "1",
            Pad.Kind.SURFACE,
            Point(x * MM, 0),
            PadStack(PadShape(kind, Point(2 * MM, MM), cornerRatio = 0.25)),
            LayerSet.of(Layer.BACK_COPPER),
        )
        val pads = listOf(PadShape.Kind.RECTANGLE, PadShape.Kind.OVAL, PadShape.Kind.ROUNDED_RECTANGLE).mapIndexed { i, kind ->
            pad(
                kind,
                5 * i,
            )
        }
        val footprint =
            Footprint(Uuid.random(random), LibraryId("", "Part"), Layer.BACK_COPPER, Transform(Point(MM, 0), Angle(90.0)), pads = pads)
        val board = Board().edited { add(footprint) }
        val keys = pads.indices.map { ItemKey(0, ItemKey.Part.PAD, it) }
        for ((i, key) in keys.withIndex()) {
            val shapes = board.outset(Outset(MM / 4), listOf(key)).board.all<BoardShape>()
            val middle = Point(MM, -5 * i * MM)
            val reach = Point(3 * MM / 4, 5 * MM / 4)
            val box = box(shapes.map { it.figure })
            assertTrue(box.origin.distanceTo(middle - reach) < 10 && box.end.distanceTo(middle + reach) < 10, "$box")
            assertTrue(shapes.all { it.layer == Layer.BACK_COPPER })
        }
        assertEquals(3, board.outset(Outset(MM / 4), keys).done)
    }
}
