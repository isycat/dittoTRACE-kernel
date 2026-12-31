package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.board.mirrored
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.area
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Transform
import dittotrace.geometry.corners
import dittotrace.geometry.reflect
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 1_000_000

class MirroringTest {
    private val random = Random(1)

    private fun newId() = Uuid.random(random)

    private fun at(x: Int, y: Int) = Point(x * MM, y * MM)

    private fun shape(figure: Figure) = BoardShape(newId(), Graphic(figure, Stroke(MM / 10)), Layer.FRONT_SILK)

    private val upright = Segment(Point.ZERO, Point(0, 1000))
    private val level = Segment(Point.ZERO, Point(1000, 0))
    private val slanted = Segment(at(3, 1), at(7, 4))

    private val line = shape(Figure.Segment(at(1, 2), at(3, 4)))
    private val footprint = Footprint(newId(), LibraryId("", "R"), Layer.FRONT_COPPER, Transform(at(5, 6)))

    private fun mirrored(vararg members: BoardItem): Pair<Mirrored, Uuid> {
        val group = Group(newId(), "", members.map { it.id })
        val board = Board().edited { (members.toList() + group).forEach(::add) }
        return board.withMirrored(listOf(group.id), upright) to group.id
    }

    private fun <T : BoardItem> Mirrored.now(item: T): BoardItem = board.items[board.handles.getValue(item.id)]

    @Test
    fun aGroupIsMirroredWholeOrNotAtAll() {
        val (whole, _) = mirrored(line)
        assertEquals(Figure.Segment(at(-1, 2), at(-3, 4)), (whole.now(line) as BoardShape).figure)
        assertTrue(whole.left.isEmpty())
        val (torn, group) = mirrored(line, footprint)
        assertEquals(line, torn.now(line))
        assertEquals(footprint, torn.now(footprint))
        assertEquals(setOf(group), torn.left)
    }

    @Test
    fun dimensionsAreMirroredWithTheirGroup() {
        val text = BoardText(newId(), StyledText("4", TextFormat(Point(MM, MM))), at(3, 1), Layer.DRAWINGS)
        val dimension = Dimension(newId(), Dimension.Aligned(height = MM), at(1, 0), at(5, 0), text)
        val (whole, _) = mirrored(line, dimension)
        val now = whole.now(dimension) as Dimension
        assertEquals(listOf(at(-1, 0), at(-5, 0), at(-3, 1)), listOf(now.start, now.end, now.text.at))
        assertEquals(-MM, (now.kind as Dimension.Aligned).height)
        assertFalse(now.text.content.format.isMirrored)
        assertNull(dimension.copy(kind = Dimension.Orthogonal(MM)).mirrored(slanted))
    }

    @Test
    fun shapesMirroredTwiceAreWhereTheyWere() {
        val ellipse = Figure.Ellipse(at(2, 3), 4 * MM, MM, Angle(20.0), Angle(10.0), Angle(100.0))
        for (axis in listOf(upright, level, slanted)) {
            val turned = ellipse.mirrored(axis, 5000) as Figure.Ellipse
            assertNear(axis.reflect(ellipse.curve().start), turned.curve().end)
            assertNear(axis.reflect(ellipse.curve().end), turned.curve().start)
            val arc = Figure.Arc.through(at(0, 0), at(3, 1), at(4, 4))
            val other = arc.mirrored(axis, 5000) as Figure.Arc
            for ((a, b) in listOf(arc.start to other.end, arc.mid to other.mid, arc.end to other.start)) assertNear(axis.reflect(a), b)
            val back = other.mirrored(axis, 5000) as Figure.Arc
            for ((a, b) in listOf(arc.start to back.start, arc.mid to back.mid, arc.end to back.end)) assertNear(a, b)
        }
        val rectangle = Figure.Rectangle(at(0, 0), at(4, 2))
        assertEquals(Box.ofCorners(at(0, 0), at(-4, 2)), (rectangle.mirrored(upright, 5000) as Figure.Rectangle).box)
        assertEquals(
            rectangle.box.corners().map(slanted::reflect).toSet(),
            corners((rectangle.mirrored(slanted, 5000) as Figure.Polygon).line).toSet(),
        )
    }

    private fun assertNear(expected: Point, actual: Point) = assertTrue((expected - actual).length <= 4, "$expected $actual")

    @Test
    fun aPadCoversTheMirrorImageOfWhatItCovered() {
        val form = PadShape(PadShape.Kind.TRAPEZOID, at(4, 2), offset = Point(MM / 2, MM / 5), delta = Point(0, MM / 2))
        for (turn in listOf(0.0, 30.0, 90.0)) {
            val pad = Pad(newId(), "1", Pad.Kind.SURFACE, at(3, 7), PadStack(form), LayerSet.of(Layer.FRONT_COPPER), angle = Angle(turn))
            for (axis in listOf(upright, level, slanted)) {
                val image = pad.mirrored(axis) as Pad
                assertEquals(pad.layers, image.layers)
                val expected = outline(pad).map(axis::reflect)
                val actual = outline(image)
                assertEquals(expected.size, actual.size)
                for (corner in expected) assertTrue(actual.any { (it - corner).length <= 4 }, "$turn $axis")
            }
        }
    }

    private fun outline(pad: Pad): List<Point> =
        corners(PlacedPad(pad, Transform()).area(Layer.FRONT_COPPER, 0, 5000, ErrorSide.INSIDE).polygons.single().outline)

    private fun corners(line: Polyline) = List(line.size) { line[it] }

    @Test
    fun textsStayReadable() {
        val format = TextFormat(Point(MM, MM), horizontal = HorizontalAlign.LEFT)
        val text = BoardText(newId(), StyledText("text", format), at(2, 1), Layer.FRONT_SILK)
        val across = (text.mirrored(upright) as BoardText).content.format
        assertEquals(format.copy(horizontal = HorizontalAlign.RIGHT), across)
        assertEquals(at(-2, 1), (text.mirrored(upright) as BoardText).at)
        assertEquals(format, (text.mirrored(level) as BoardText).content.format)
        val box = BoardTextBox(newId(), text.content, Figure.Rectangle(at(1, 1), at(5, 3)), Margins(0, 0, 0, 0), Layer.FRONT_SILK)
        assertEquals(Box.ofCorners(at(-5, 1), at(-1, 3)), ((box.mirrored(upright) as BoardTextBox).outline as Figure.Rectangle).box)
    }

    @Test
    fun constraintsFollowTheEndsOfArcs() {
        val arc = shape(Figure.Arc.through(at(0, 0), at(3, 1), at(4, 4)))
        fun joint(anchor: Constraint.Anchor) =
            Constraint(newId(), Constraint.Kind.COINCIDENT, listOf(Constraint.Member(line.id, anchor), Constraint.Member(arc.id, anchor)))
        val constraint = joint(Constraint.Anchor.START)
        val board = Board().edited { listOf(arc, line, constraint).forEach(::add) }
        val now = board.withMirrored(listOf(arc.id, line.id), slanted).now(constraint) as Constraint
        assertEquals(joint(Constraint.Anchor.START).members[0], now.members[0])
        assertEquals(joint(Constraint.Anchor.END).members[1], now.members[1])
    }
}
