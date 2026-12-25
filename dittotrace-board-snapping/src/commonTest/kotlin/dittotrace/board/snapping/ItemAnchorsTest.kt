package dittotrace.board.snapping

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.LocalGrid
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.ReferencePoint
import dittotrace.board.TrackArc
import dittotrace.board.Zone
import dittotrace.board.view.FootprintItem
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.KeyPointKind
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.snapping.ItemAnchor
import dittotrace.snapping.ItemAnchor.Role
import dittotrace.snapping.SnapSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ItemAnchorsTest {
    private val bench = Bench()

    private fun anchors(item: BoardItem, near: Point = Point.ZERO, isSource: Boolean = false): List<ItemAnchor> {
        bench.put(item)
        return bench.view()[bench.key(item)]!!.anchors(near, isSource)
    }

    private fun List<ItemAnchor>.of(kind: KeyPointKind?) = filter { it.kind == kind }.map { it.at }.toSet()

    @Test
    fun anArcIsDraggedByItsMiddleAndNotItsCenter() {
        val arc = TrackArc(bench.nextId(), at(3000, 5000), at(3500, 4700), at(4500, 5000), 250_000, Layer.FRONT_COPPER)
        val source = anchors(arc, isSource = true)
        assertTrue(source.none { it.role == Role.ORIGIN })
        assertTrue(source.any { it.at == arc.mid && it.role == Role.CORNER })
        val center = anchors(arc).single { it.role == Role.ORIGIN }
        assertEquals(KeyPointKind.CENTER to false, center.kind to center.isTarget)
    }

    private fun shape(figure: Figure) = anchors(
        BoardShape(bench.nextId(), Graphic(figure, Stroke(100_000)), Layer.FRONT_SILK),
        at(50, -10),
    )

    @Test
    fun shapesHaveTheirEndsMiddlesAndCenters() {
        val line = shape(Figure.Segment(at(0, 0), at(100, 0)))
        assertEquals(setOf(at(0, 0), at(100, 0)) to setOf(at(50, 0)), line.of(KeyPointKind.END) to line.of(KeyPointKind.MIDDLE))
        val box = shape(Figure.Rectangle(at(0, 0), at(100, 60)))
        assertEquals(setOf(at(0, 0), at(100, 0), at(100, 60), at(0, 60)), box.of(KeyPointKind.CORNER))
        assertEquals(setOf(at(50, 0), at(100, 30), at(50, 60), at(0, 30)), box.of(KeyPointKind.MIDDLE))
        assertEquals(setOf(at(50, 30)), box.of(KeyPointKind.CENTER))
        val circle = shape(Figure.Circle(at(0, 0), 50 * MM))
        assertEquals(setOf(at(5000, 0), at(-5000, 0), at(0, 5000), at(0, -5000)), circle.of(KeyPointKind.QUADRANT))
        val ellipse = shape(Figure.Ellipse(at(0, 0), 50 * MM, 20 * MM, Angle.QUARTER))
        assertEquals(setOf(at(0, 5000), at(0, -5000), at(2000, 0), at(-2000, 0)), ellipse.of(KeyPointKind.QUADRANT))
    }

    @Test
    fun aZoneIsDraggedByItsNearestSide() {
        val outline = PolygonSet(Box(0, 0, MM, MM)).polygons.single()
        val anchors = anchors(Zone(bench.nextId(), outline, LayerSet.of(Layer.FRONT_COPPER)), at(50, -10))
        assertEquals(setOf(at(0, 0), at(100, 0), at(100, 100), at(0, 100)), anchors.filter { it.isTarget }.map { it.at }.toSet())
        assertEquals(at(50, 0) to Role.OUTLINE, anchors.single { !it.isTarget }.let { it.at to it.role })
    }

    @Test
    fun aPadHasTheCornersAndMiddlesOfItsShapeAndItsHole() {
        fun pad(shape: PadShape, isSource: Boolean = false): List<ItemAnchor> {
            val pad =
                Pad(
                    bench.nextId(),
                    "1",
                    Pad.Kind.SURFACE,
                    Point.ZERO,
                    PadStack(shape),
                    LayerSet.of(Layer.FRONT_COPPER),
                    angle = Angle.QUARTER,
                )
            val footprint = bench.put(
                Footprint(bench.nextId(), LibraryId("", ""), Layer.FRONT_COPPER, Transform(at(1000, 0)), pads = listOf(pad)),
            )
            return (bench.view()[bench.key(footprint)] as FootprintItem).pads.single().anchors(Point.ZERO, isSource)
        }
        val size = at(200, 100)
        val plain = pad(PadShape(PadShape.Kind.RECTANGLE, size))
        assertEquals(setOf(at(950, -100), at(1050, -100), at(950, 100), at(1050, 100)), plain.of(KeyPointKind.CORNER))
        assertEquals(setOf(at(1000, 0)), plain.of(KeyPointKind.CENTER))
        assertEquals(listOf(at(1000, 0)), pad(PadShape(PadShape.Kind.RECTANGLE, size), isSource = true).map { it.at })
        val oval = pad(PadShape(PadShape.Kind.OVAL, size))
        assertEquals(setOf(at(1000, 100), at(1000, -100)), oval.of(KeyPointKind.QUADRANT))
        assertEquals(setOf(at(1050, 0), at(950, 0)), oval.of(KeyPointKind.MIDDLE))
    }

    @Test
    fun aFootprintIsArrangedWithoutItsTexts() {
        val fab = BoardShape(bench.nextId(), Graphic(Figure.Rectangle(at(-100, -50), at(100, 50)), Stroke(0)), Layer.FRONT_FABRICATION)
        val text = BoardText(bench.nextId(), StyledText("far away", TextFormat(at(100, 100))), at(9000, 9000), Layer.FRONT_SILK)
        val footprint = bench.put(Footprint(bench.nextId(), LibraryId("", ""), Layer.FRONT_COPPER, drawings = listOf(fab, text)))
        val snapping = BoardSnapping(bench.view(), listOf(bench.key(footprint)))
        assertEquals(SnapSource.Held.Bounds(1, 1), snapping.dragOrigin(at(1, 1), MM).held)
        assertEquals(Point.ZERO, snapping.dragOrigin(at(1, 1), MM).at)
    }

    @Test
    fun aDimensionHasItsMeasuredPointsAndTheEndsOfItsLine() {
        val text = BoardText(bench.nextId(), StyledText("", TextFormat(at(100, 100))), at(500, 900), Layer.FRONT_SILK)
        fun points(kind: Dimension.Kind) = anchors(Dimension(bench.nextId(), kind, at(0, 0), at(1000, 0), text)).map { it.at }.toSet()
        val ends = setOf(at(0, 0), at(1000, 0))
        assertEquals(ends + at(0, 300) + at(1000, 300), points(Dimension.Aligned(3 * MM)))
        assertEquals(ends + at(500, 900) + at(1200, 0), points(Dimension.Radial(2 * MM)))
        assertEquals(ends + at(500, 900), points(Dimension.Leader()))
        assertEquals(ends + at(-1000, 0) + at(0, 1000) + at(0, -1000), points(Dimension.Center))
    }

    @Test
    fun localGridsAndPointsCanBeHeld() {
        val square = LocalGrid(bench.nextId(), at(100, 100), LocalGrid.Square(at(50, 20), at(10, 10)), Angle.QUARTER)
        assertEquals(setOf(at(80, 50), at(120, 50), at(80, 150), at(120, 150)), square.anchors(Point.ZERO).of(KeyPointKind.CORNER))
        val round = square.copy(pitch = LocalGrid.Polar(50 * MM, Angle.HALF, MM, Angle(10.0)), rotation = Angle.ZERO)
        assertEquals(setOf(at(5100, 100), at(-4900, 100), at(100, 5100)), round.anchors(Point.ZERO).of(KeyPointKind.CORNER))
        assertEquals(listOf(at(5, 5)), ReferencePoint(bench.nextId(), at(5, 5), Layer.FRONT_SILK).anchors(Point.ZERO).map { it.at })
    }
}
