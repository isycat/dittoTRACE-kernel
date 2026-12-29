package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardTextBox
import dittotrace.board.Constraint
import dittotrace.board.Drill
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TableBody
import dittotrace.board.edited
import dittotrace.board.moved
import dittotrace.board.withSizes
import dittotrace.drawing.Figure
import dittotrace.drawing.Margins
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.handles.HandleId
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandleDragTest {
    private val bench = Bench()

    private fun figure(board: Board, shape: BoardShape) = (board.items[bench.handle(shape)] as BoardShape).figure

    private fun drag(shape: BoardShape, id: HandleId) = HandleDrag(bench.board, bench.handle(shape), id)

    private fun assertNear(expected: Point, actual: Point) = assertTrue((expected - actual).length <= 5000, "$expected, $actual")

    @Test
    fun aPlaceThatLeadsGoesAllTheWay() {
        val line = bench.line(at(0, 0), at(0, 1000))
        bench.constrain(Constraint.Kind.VERTICAL, Constraint.Member(line.id))
        val drag = HandleDrag(bench.board, bench.handle(line), HandleId(1), leads = true)
        val moved = figure(drag.dragTo(at(400, 1500)), line) as Figure.Segment
        assertNear(at(400, 1500), moved.end)
        assertNear(at(400, 0), moved.start)
    }

    @Test
    fun whatIsTiedToTheHandleComesAlong() {
        val line = bench.line(at(0, 0), at(1000, 0))
        val next = bench.line(at(1000, 0), at(1000, 1000))
        val ends = listOf(Constraint.Member(line.id, Constraint.Anchor.END), Constraint.Member(next.id, Constraint.Anchor.START))
        bench.constrain(Constraint.Kind.COINCIDENT, ends[0], ends[1])
        bench.constrain(Constraint.Kind.HORIZONTAL, Constraint.Member(line.id))
        val board = drag(line, HandleId(1)).dragTo(at(1300, 40))
        val (moved, follower) = listOf(line, next).map { figure(board, it) as Figure.Segment }
        assertTrue(abs(moved.end.x - 1_300_000) <= 5000 && moved.end.y in 10_000..40_000)
        assertNear(moved.end, follower.start)
        assertNear(Point(moved.start.x, moved.end.y), moved.start)
    }

    @Test
    fun theWayThereDoesNotMatter() {
        val polygon = bench.polygon(SQUARE)
        val drag = drag(polygon, HandleId(0, isSide = true))
        drag.dragTo(at(500, 700))
        drag.dragTo(at(-70, -20))
        val expected = drag(polygon, HandleId(0, isSide = true)).dragTo(at(55, 25))
        assertEquals(figure(expected, polygon), figure(drag.dragTo(at(55, 25)), polygon))
    }

    @Test
    fun aSideThatVanishedIsGoneAtTheEnd() {
        val polygon = bench.polygon(SQUARE)
        val drag = drag(polygon, HandleId(1))
        assertEquals(4, (figure(drag.dragTo(at(0, 0)), polygon) as Figure.Polygon).line.size)
        assertEquals(3, (figure(drag.finish(at(0, 0)), polygon) as Figure.Polygon).line.size)
    }

    @Test
    fun padsKeepTheirCopperAroundTheirHole() {
        val stack = PadStack(PadShape(kind = PadShape.Kind.RECTANGLE, size = Point(2 * MM, MM)))
        val pad = Pad(bench.nextId(), "1", Pad.Kind.SURFACE, Point.ZERO, stack, LayerSet.of(Layer.FRONT_COPPER))
        val transform = Transform(Point(10 * MM, 0), Angle.QUARTER)
        val handles = checkNotNull(pad.handles(Layer.FRONT_COPPER, transform))
        val corner = handles.all[2].at
        val wide = handles.moved(HandleId(2), corner + (corner - Point(10 * MM, 0))) as Pad
        val center = Point(10 * MM, 0) + (corner - Point(10 * MM, 0)) / 2
        assertEquals(center, transform.apply(wide.at))
        assertEquals(Point(3 * MM, 3 * MM / 2), wide.stack.shape(Layer.FRONT_COPPER).size)
        val drilled = pad.copy(stack = stack.copy(drill = Drill(Point(MM / 2, MM / 2))))
        val small = checkNotNull(drilled.handles(Layer.FRONT_COPPER)).moved(HandleId(0), Point(MM, MM)) as Pad
        val shape = small.stack.shape(Layer.FRONT_COPPER)
        assertEquals(Point.ZERO, small.at)
        assertEquals(MM + MM / 4 + 25_400, shape.size.x)
        assertEquals((MM - shape.size.x / 2), shape.offset.x)
        val round = pad.copy(stack = PadStack(PadShape(size = Point(MM, MM))))
        val big = checkNotNull(round.handles(Layer.FRONT_COPPER)).moved(HandleId(0), Point(0, 3 * MM)) as Pad
        assertEquals(Point(6 * MM, 6 * MM), big.stack.shape(Layer.FRONT_COPPER).size)
        val drawn = pad.copy(stack = PadStack(PadShape(kind = PadShape.Kind.CUSTOM)))
        assertNull(drawn.handles(Layer.FRONT_COPPER))
    }

    private fun table(angle: Angle = Angle.ZERO): BoardTable {
        val content = StyledText("", TextFormat(Point(MM, MM), angle = angle))
        val cells = List(4) { i ->
            val corner = Point(i % 2 * 10 * MM, i / 2 * 5 * MM)
            val outline = Figure.Rectangle(corner, corner + Point(10 * MM, 5 * MM))
            BoardTableCell(BoardTextBox(bench.nextId(), content, outline, Margins(0, 0, 0, 0), Layer.FRONT_SILK))
        }
        return BoardTable(bench.nextId(), TableBody(listOf(10 * MM, 10 * MM), listOf(5 * MM, 5 * MM), cells), Layer.FRONT_SILK)
    }

    private fun boxes(table: BoardTable) = table.body.cells.map { (it.box.outline as Figure.Rectangle).box }

    @Test
    fun cellsSetTheSizesOfTheirColumnAndRow() {
        val table = table()
        val wide = table.cellHandles(0, 0).moved(HandleId(0), Point(14 * MM, 0)) as BoardTable
        assertEquals(listOf(14 * MM, 10 * MM), wide.body.columnWidths)
        assertEquals(listOf(0, 14 * MM, 0, 14 * MM), boxes(wide).map { it.left })
        val high = table.cellHandles(1, 1).shifted(setOf(HandleId(1)), Point(MM, 2 * MM)) as BoardTable
        assertEquals(listOf(5 * MM, 7 * MM), high.body.rowHeights)
        assertEquals(listOf(5 * MM, 5 * MM, 12 * MM, 12 * MM), boxes(high).map { it.bottom })
        val least = table.cellHandles(0, 1).moved(HandleId(0), Point.ZERO) as BoardTable
        assertEquals(listOf(10 * MM, 25_400), least.body.columnWidths)
    }

    @Test
    fun aTurnedTableKeepsItsFirstCorner() {
        val table = table(Angle.QUARTER).withSizes(listOf(10 * MM, 10 * MM), listOf(5 * MM, 5 * MM))
        fun corner(table: BoardTable) = checkNotNull(table.body.cells[0].box.handles()).all[0].at
        val handles = table.cellHandles(0, 0)
        val wide = handles.shifted(setOf(HandleId(0)), Point(MM, -3 * MM)) as BoardTable
        assertEquals(listOf(13 * MM, 10 * MM), wide.body.columnWidths)
        assertEquals(corner(table), corner(wide))
        assertEquals(corner(table) + Point(0, -13 * MM), checkNotNull(wide.body.cells[1].box.handles()).all[0].at)
        assertEquals(corner(table) + at(7, 0), corner(table.moved(at(7, 0)) as BoardTable))
    }

    @Test
    fun tablesStayInPlaceAsTheirCellsChange() {
        for (angle in listOf(Angle.ZERO, Angle.QUARTER)) {
            val table = table(angle).withSizes(listOf(10 * MM, 20 * MM), listOf(5 * MM, 5 * MM))
            fun corner(table: BoardTable) = checkNotNull(table.body.cells[0].box.handles()).all[0].at
            val left = checkNotNull(table.edited { it.without(columns = setOf(0)) })
            assertEquals(corner(table) to listOf(20 * MM), corner(left) to left.body.columnWidths)
            val merged = checkNotNull(table.edited { it.merged(0..1, 0..1) })
            assertEquals(30L * MM to 10L * MM, boxes(merged)[0].let { it.width to it.height })
            assertEquals(corner(table), corner(merged))
            assertEquals(null, table.edited { it.without(rows = setOf(0, 1)) })
        }
    }
}
