package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val MM = 1_000_000

class PlacedTest {
    private val drill = Drill(Point(MM / 2, MM / 2))

    private fun round(size: Int) = PadShape(size = Point(size, size))

    private fun pad(stack: PadStack, at: Point = Point.ZERO, angle: Angle = Angle.ZERO) =
        Pad(Uuid.random(), "1", Pad.Kind.PLATED_HOLE, at, stack, LayerSet.ALL_COPPER, angle)

    @Test
    fun mouthsOfTheMaskAreAsTheCopperOfTheirSide() {
        val shapes = mapOf(Layer.FRONT_COPPER to round(MM), Layer.BACK_COPPER to round(2 * MM))
        val placed = PlacedPad(pad(PadStack(shapes, PadStack.Mode.PER_LAYER, drill)), Transform())
        assertEquals(MM / 2, assertIs<Disc>(placed.shape(Layer.FRONT_MASK)).circle.radius)
        assertEquals(MM, assertIs<Disc>(placed.shape(Layer.BACK_MASK)).circle.radius)
        assertEquals(MM, placed.size(Layer.FRONT_MASK).x)
        assertEquals(2 * MM, placed.size(Layer.BACK_MASK).x)
    }

    @Test
    fun partsOfFootprintsTurnAndGrowWithThem() {
        val slot = PadShape(PadShape.Kind.OVAL, Point(2 * MM, MM), offset = Point(MM, 0))
        val line = BoardShape(
            Uuid.random(),
            Graphic(Figure.Segment(Point.ZERO, Point(MM, 0)), Stroke(MM / 10)),
            Layer.FRONT_SILK,
        )
        val footprint = Footprint(
            Uuid.random(),
            LibraryId("", "Part"),
            Layer.FRONT_COPPER,
            Transform(Point(10 * MM, 0), Angle.QUARTER, 2.0, 2.0),
            pads = listOf(pad(PadStack(slot), Point(3 * MM, 0))),
            drawings = listOf(line),
        )
        val placed = footprint.placed.pads.single()
        assertEquals(Point(10 * MM, -6 * MM), placed.at)
        assertEquals(Point(4 * MM, 2 * MM), placed.size(Layer.FRONT_COPPER))
        assertEquals(Point(10 * MM, -8 * MM), placed.center(Layer.FRONT_COPPER))
        assertEquals(2L * MM, placed.shape(Layer.FRONT_COPPER).box.width)
        val drawn = assertIs<BoardShape>(footprint.placed.drawings.single()).graphic
        assertEquals(Figure.Segment(Point(10 * MM, 0), Point(10 * MM, -2 * MM)), drawn.figure)
        assertEquals(MM / 5, drawn.stroke.width)
    }

    @Test
    fun drillingFromASideTakesCopperAsDeepAsItGoes() {
        val board = Board(layers = BoardLayers(LayerSet.copper(4)))
        val wide = Drill(Point(MM, MM), first = Layer.BACK_COPPER, last = Layer.IN_2)
        val drilled = PadStack(round(2 * MM), drill).copy(secondDrill = wide)
        assertEquals(
            listOf(0, 0, MM, MM),
            listOf(Layer.FRONT_COPPER, Layer.IN_1, Layer.IN_2, Layer.BACK_COPPER).map { drilled.clearedWidth(it, board) },
        )
        val bore = PadStack(round(2 * MM), drill).copy(front = SideFinish(HoleMouth(isCone = false, size = MM, depth = MM / 10)))
        assertEquals(listOf(MM, 0), listOf(Layer.FRONT_COPPER, Layer.IN_1).map { bore.clearedWidth(it, board) })
    }

    @Test
    fun aSlotIsAsWideAsItsNarrowSide() {
        val slot = Drill(Point(3 * MM, MM), isSlot = true)
        assertEquals(MM, PadStack(round(4 * MM), slot).widestHole)
        assertEquals(MM, PlacedPad(pad(PadStack(round(4 * MM), slot)), Transform()).widestHole?.width)
    }
}
