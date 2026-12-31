package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Constraint.Anchor
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 1_000_000

class LineCornersTest {
    private val random = Random(1)

    private fun shape(figure: Figure) = BoardShape(Uuid.random(random), Graphic(figure, Stroke(MM / 10)), Layer.EDGE_CUTS)

    private fun line(x1: Int, y1: Int, x2: Int, y2: Int) = shape(Figure.Segment(Point(x1 * MM, y1 * MM), Point(x2 * MM, y2 * MM)))

    private fun board(vararg items: BoardItem) = Board().edited { items.forEach { add(it) } }

    private fun Board.with(style: CornerStyle, vararg shapes: BoardShape) = withCorners(
        shapes.map {
            handles.getValue(it.id)
        },
        style,
        random,
    )

    private fun Board.ends(line: BoardShape): Figure.Segment = (items[handles.getValue(line.id)] as BoardShape).figure as Figure.Segment

    private fun joint(a: BoardShape, atA: Anchor, b: BoardShape, atB: Anchor) = Constraint(
        Uuid.random(random),
        Constraint.Kind.COINCIDENT,
        listOf(Constraint.Member(b.id, atB), Constraint.Member(a.id, atA)),
    )

    private fun Board.placeOf(member: Constraint.Member): Point {
        val figure = (items[handles.getValue(member.id)] as BoardShape).figure
        val (start, end) = if (figure is Figure.Arc) figure.start to figure.end else (figure as Figure.Segment).run { start to end }
        return if (member.anchor == Anchor.START) start else end
    }

    /** Each line is held by a joint of its own, at the place it ends at, to something that was put in. */
    private fun checkHeld(board: Board, lines: List<BoardShape>) {
        val joints = board.all<Constraint>()
        assertEquals(lines.size, joints.size)
        for ((line, joint) in lines.map { line -> line to joints.single { joint -> joint.members.any { it.id == line.id } } }) {
            val (own, other) = joint.members.partition { it.id == line.id }.let { it.first.single() to it.second.single() }
            assertTrue(other.id !in lines.map { it.id })
            assertEquals(board.placeOf(own), board.placeOf(other))
        }
    }

    @Test
    fun aJointFollowsWhatIsPutBetweenItsLines() {
        val styles = listOf(CornerStyle.Round(MM) to 1, CornerStyle.Cut(MM) to 1, CornerStyle.Dogbone(MM) to 1)
        for ((style, count) in styles) {
            val lines = listOf(line(0, 0, 10, 0), line(10, 0, 10, 10))
            val changed = board(
                *lines.toTypedArray(),
                joint(lines[0], Anchor.END, lines[1], Anchor.START),
            ).with(style, *lines.toTypedArray())
            assertEquals(1 to 0, changed.done to changed.failed)
            assertEquals(lines.size + count, changed.board.all<BoardShape>().size)
            assertEquals(Point.ZERO, changed.board.ends(lines[0]).start)
            assertEquals(Point(10 * MM, 10 * MM), changed.board.ends(lines[1]).end)
            checkHeld(changed.board, lines)
        }
    }

    @Test
    fun aNarrowDogboneHasSlots() {
        val lines = listOf(line(0, 0, 20, 0), line(20, 0, 10, 10))
        val board = board(*lines.toTypedArray(), joint(lines[0], Anchor.END, lines[1], Anchor.START))
        val changed = board.with(CornerStyle.Dogbone(MM, hasSlots = true), *lines.toTypedArray())
        assertTrue(changed.isNarrow)
        assertEquals(5, changed.board.all<BoardShape>().size)
        checkHeld(changed.board, lines)
        assertEquals(3, board.with(CornerStyle.Dogbone(MM), *lines.toTypedArray()).board.all<BoardShape>().size)
    }

    @Test
    fun allCornersOfARectangleAreRounded() {
        val rectangle = shape(Figure.Rectangle(Point.ZERO, Point(10 * MM, 5 * MM)))
        val rounded = board(rectangle).with(CornerStyle.Round(MM), rectangle)
        assertEquals(4, rounded.done)
        val figures = rounded.board.all<BoardShape>().map { it.figure }
        val arcs = figures.filterIsInstance<Figure.Arc>()
        assertEquals(listOf(MM, MM, MM, MM), arcs.map { it.radius })
        val lines = figures.filterIsInstance<Figure.Segment>()
        assertEquals(4, lines.size)
        val ends = arcs.flatMap { listOf(it.start, it.end) } + lines.flatMap { listOf(it.start, it.end) }
        assertTrue(ends.groupBy { it }.values.all { it.size == 2 })
        val corners = listOf(Point.ZERO, Point(10 * MM, 0), Point(0, 10 * MM))
        val triangle = shape(Figure.Polygon(Polyline(corners, closed = true)))
        assertEquals(3, board(triangle).with(CornerStyle.Cut(MM, 2 * MM), triangle).done)
    }

    @Test
    fun cornersThatAreTooShortStay() {
        val lines = listOf(line(0, 0, 1, 0), line(1, 0, 1, 10))
        for (style in listOf(CornerStyle.Round(2 * MM), CornerStyle.Cut(2 * MM))) {
            val changed = board(*lines.toTypedArray()).with(style, *lines.toTypedArray())
            assertEquals(0 to 1, changed.done to changed.failed)
            assertEquals(lines.map { it.figure }, changed.board.all<BoardShape>().map { it.figure })
        }
        val used = board(*lines.toTypedArray()).with(CornerStyle.Cut(MM), *lines.toTypedArray())
        assertEquals(2, used.board.all<BoardShape>().size)
        assertNull(used.board.handles[lines[0].id])
    }

    @Test
    fun aStraightJointIsNoCorner() {
        val lines = arrayOf(line(0, 0, 5, 0), line(5, 0, 10, 0))
        assertEquals(0 to 0, board(*lines).with(CornerStyle.Round(MM), *lines).let { it.done to it.failed })
        val apart = arrayOf(line(0, 0, 5, 0), line(6, 0, 6, 10))
        assertEquals(0 to 0, board(*apart).with(CornerStyle.Round(MM), *apart).let { it.done to it.failed })
    }

    @Test
    fun linesAreDrawnOutToWhereTheyMeet() {
        val first = line(0, 0, 5, 0)
        val second = line(10, 3, 10, 10)
        val board = assertNotNull(board(first, second).withLinesMeeting(0, 1))
        assertEquals(Point.ZERO to Point(10 * MM, 0), board.ends(first).run { start to end })
        assertEquals(Point(10 * MM, 0) to Point(10 * MM, 10 * MM), board.ends(second).run { start to end })
        assertNull(board.withLinesMeeting(0, 1))
        assertNull(board(first, line(0, 1, 5, 1)).withLinesMeeting(0, 1))
        val onto = assertNotNull(board(line(0, 0, 10, 0), line(5, 5, 5, 10)).withLinesMeeting(0, 1)).all<BoardShape>()
        assertEquals(Figure.Segment(Point.ZERO, Point(10 * MM, 0)), onto[0].figure)
        assertEquals(Figure.Segment(Point(5 * MM, 0), Point(5 * MM, 10 * MM)), onto[1].figure)
    }
}
