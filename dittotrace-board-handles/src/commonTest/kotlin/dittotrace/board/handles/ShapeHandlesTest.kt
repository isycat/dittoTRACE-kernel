package dittotrace.board.handles

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardTextBox
import dittotrace.board.LocalGrid
import dittotrace.board.view.DrawnItem
import dittotrace.drawing.Figure
import dittotrace.drawing.Margins
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.corners
import dittotrace.handles.ArcHold
import dittotrace.handles.HandleId
import dittotrace.model.Layer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShapeHandlesTest {
    private val bench = Bench()

    private fun handles(figure: Figure, hold: ArcHold = ArcHold.CENTER) = assertNotNull(bench.shape(figure).handles(hold = hold))

    private fun figure(item: BoardItem) = (item as BoardShape).figure

    private fun moved(figure: Figure, index: Int, to: Point, hold: ArcHold = ArcHold.CENTER) =
        figure(handles(figure, hold).moved(HandleId(index), to))

    private fun side(index: Int) = HandleId(index, isSide = true)

    private fun assertNear(expected: Point, actual: Point, reach: Int = 2) =
        assertTrue(abs(expected.x - actual.x) <= reach && abs(expected.y - actual.y) <= reach, "$expected, $actual")

    @Test
    fun theOppositeCornerOfARectangleStays() {
        val figure = Figure.Rectangle(at(100, 0), at(0, 100))
        assertEquals(Figure.Rectangle(at(100, 10), at(20, 100)), moved(figure, 0, at(20, 10)))
        assertEquals(Figure.Rectangle(at(110, 0), at(0, 120)), moved(figure, 2, at(110, 120)))
        assertEquals(Figure.Rectangle(at(105, 5), at(5, 105)), moved(figure, 4, at(55, 55)))
        assertEquals(Figure.Rectangle(at(130, 0), at(0, 100)), figure(handles(figure).moved(side(1), at(130, 70))))
    }

    @Test
    fun aRectangleKeepsALeastSize() {
        val figure = Figure.Rectangle(at(0, 0), at(100, 100))
        assertEquals(Figure.Rectangle(Point(74_600, 74_600), at(100, 100)), moved(figure, 0, at(200, 200)))
    }

    @Test
    fun theChosenCornersOfARectangleMoveTheirSides() {
        val figure = Figure.Rectangle(at(0, 0), at(100, 100))
        fun shifted(vararg corners: Int) = figure(handles(figure).shifted(corners.mapTo(HashSet()) { HandleId(it) }, at(10, 20)))
        assertEquals(Figure.Rectangle(at(10, 20), at(100, 100)), shifted(0))
        assertEquals(Figure.Rectangle(at(10, 20), at(110, 100)), shifted(0, 1))
        assertEquals(Figure.Rectangle(at(10, 20), at(110, 120)), shifted(0, 2))
    }

    @Test
    fun aHandleRoundsTheCorners() {
        val figure = Figure.Rectangle(at(0, 0), at(100, 60), 10_000)
        assertEquals(at(90, 0), handles(figure).all.first { it.id == HandleId(5) }.at)
        assertEquals(20_000, (moved(figure, 5, at(80, 5)) as Figure.Rectangle).cornerRadius)
        assertEquals(30_000, (moved(figure, 5, at(0, 0)) as Figure.Rectangle).cornerRadius)
        assertEquals(0, (moved(figure, 5, at(120, 0)) as Figure.Rectangle).cornerRadius)
    }

    @Test
    fun circlesMoveAndGrow() {
        val figure = Figure.Circle(at(0, 0), at(50, 0))
        assertEquals(Figure.Circle(at(10, 10), at(60, 10)), moved(figure, 0, at(10, 10)))
        assertEquals(Figure.Circle(at(0, 0), at(0, 80)), moved(figure, 1, at(0, 80)))
    }

    @Test
    fun anEllipseIsSetByTheEndsOfItsRadii() {
        val figure = Figure.Ellipse(at(0, 0), 100_000, 50_000)
        assertEquals(listOf(at(0, 0), at(100, 0), at(0, 50)), handles(figure).all.map { it.at })
        val turned = moved(figure, 1, at(0, 200)) as Figure.Ellipse
        assertEquals(200_000 to Angle.QUARTER, turned.majorRadius to turned.rotation)
        assertEquals(70_000, (moved(figure, 2, at(33, -70)) as Figure.Ellipse).minorRadius)
        val arc = figure.copy(startAngle = Angle.ZERO, endAngle = Angle.QUARTER)
        val started = moved(arc, 3, at(0, -10)) as Figure.Ellipse
        assertEquals(-90.0 to 0.0, checkNotNull(started.startAngle).degrees to checkNotNull(started.endAngle).degrees)
        assertEquals(180.0, checkNotNull((moved(arc, 4, at(-10, 0)) as Figure.Ellipse).endAngle).degrees)
    }

    /** From (100, 0) over (0, 100) to (-100, 0). */
    private val half = Figure.Arc.through(at(100, 0), at(0, 100), at(-100, 0))

    private fun index(at: Point) = handles(half).all.indexOfFirst { it.at == at }

    @Test
    fun anArcKeepsItsCenter() {
        val wide = moved(half, index(at(100, 0)), at(0, -200)) as Figure.Arc
        assertEquals(at(0, 0), wide.center)
        assertEquals(setOf(at(0, -200), at(-200, 0)), setOf(wide.start, wide.end))
        assertEquals(150_000, (moved(half, 1, at(0, 150)) as Figure.Arc).radius)
        assertEquals(half.moved(at(5, 5)), moved(half, 3, at(5, 5)))
    }

    @Test
    fun anArcKeepsItsCircle() {
        val turned = moved(half, index(at(100, 0)), at(0, -200), ArcHold.CIRCLE) as Figure.Arc
        assertEquals(setOf(at(0, -100), at(-100, 0)), setOf(turned.start, turned.end))
    }

    @Test
    fun anArcKeepsItsEnds() {
        val flat = moved(half, 3, at(7, -40), ArcHold.ENDS) as Figure.Arc
        assertEquals(Triple(at(0, -40), half.start, half.end), Triple(flat.center, flat.start, flat.end))
        val high = moved(half, 1, at(9, 200), ArcHold.ENDS) as Figure.Arc
        assertEquals(half.start to half.end, high.start to high.end)
        assertNear(at(0, 200), high.mid)
        val near = moved(half, 1, at(0, -50), ArcHold.ENDS) as Figure.Arc
        assertTrue(near.mid.y in 1..3000)
    }

    @Test
    fun anArcKeepsItsDirectionAtTheOtherEnd() {
        val fixed = at(-100, 0)
        val small = moved(half, index(at(100, 0)), at(50, 0), ArcHold.ENDS) as Figure.Arc
        assertNear(at(-25, 0), small.center)
        assertTrue(fixed in listOf(small.start, small.end) && small.mid.y > 40_000)
        val quarter = moved(half, index(at(100, 0)), at(0, 100), ArcHold.ENDS) as Figure.Arc
        assertNear(at(0, 0), quarter.center)
    }

    @Test
    fun aTextBoxKeepsRoomForItsText() {
        val format = TextFormat(Point(MM, MM))
        val box = bench.put(
            BoardTextBox(
                bench.nextId(),
                StyledText("A", format),
                Figure.Rectangle(Point.ZERO, Point(10 * MM, 5 * MM)),
                Margins(100_000, 100_000, 100_000, 100_000),
                Layer.FRONT_SILK,
            ),
        )
        val form = (assertNotNull(bench.view()[bench.key(box)]) as DrawnItem).form
        val flat = checkNotNull(box.handles(form)).moved(HandleId(2), Point(10 * MM, 100)) as BoardTextBox
        assertTrue((flat.outline as Figure.Rectangle).end.y > MM)
        val upright = box.copy(content = StyledText("A", format.copy(angle = Angle.QUARTER)))
        val handles = checkNotNull(upright.handles())
        val corner = handles.all[0].at
        assertEquals(Point((2.5 * MM).toInt(), (7.5 * MM).toInt()), corner)
        val turned = handles.moved(HandleId(0), corner + Point(0, 2 * MM)) as BoardTextBox
        assertEquals(12L * MM to 5L * MM, (turned.outline as Figure.Rectangle).box.run { width to height })
        assertEquals(corner + Point(0, 2 * MM), checkNotNull(turned.handles()).all[0].at)
    }

    @Test
    fun aSquareCodeStaysSquare() {
        val code = Barcode(bench.nextId(), Point.ZERO, Layer.FRONT_SILK, "A", size = Point(10 * MM, 10 * MM))
        val big = checkNotNull(code.handles()).moved(HandleId(2), Point(9 * MM, 7 * MM)) as Barcode
        assertEquals(Point(14 * MM, 14 * MM) to Point(2 * MM, 2 * MM), big.size to big.at)
        val moved = checkNotNull(code.handles()).moved(HandleId(4), Point(3, 4)) as Barcode
        assertEquals(code.copy(at = Point(3, 4)), moved)
        val wide = checkNotNull(code.copy(kind = Barcode.Kind.CODE_39).handles()).moved(side(1), Point(15 * MM, 0)) as Barcode
        assertEquals(Point(20 * MM, 10 * MM), wide.size)
    }

    @Test
    fun gridsAreSizedByTheirCorners() {
        val grid = LocalGrid(bench.nextId(), at(10, 10), LocalGrid.Square(at(50, 40), at(1, 1)), rotation = Angle.QUARTER)
        val handles = checkNotNull(grid.handles())
        assertEquals(Box(-30_000, -40_000, 50_000, 60_000).corners().toList().toSet(), handles.all.drop(1).mapTo(HashSet()) { it.at })
        val sized = handles.moved(HandleId(1), at(10, 10) + at(70, 60)) as LocalGrid
        assertEquals(at(60, 70), (sized.pitch as LocalGrid.Square).extent)
        val round = grid.copy(rotation = Angle.ZERO, pitch = LocalGrid.Polar(100_000, Angle.QUARTER, 1000, Angle(10.0)))
        val wide = checkNotNull(round.handles()).moved(HandleId(2), at(10, 10) + at(-200, 0)) as LocalGrid
        assertEquals(200_000 to Angle.HALF, (wide.pitch as LocalGrid.Polar).run { radius to sweep })
        val turned = checkNotNull(round.handles()).moved(HandleId(1), at(10, 10) + at(0, -100)) as LocalGrid
        assertEquals(Angle.QUARTER to Angle.HALF, turned.rotation to (turned.pitch as LocalGrid.Polar).sweep)
    }
}
