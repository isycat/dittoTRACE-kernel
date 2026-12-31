package dittotrace.board.handles

import dittotrace.board.AlignmentTarget
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.FootprintField
import dittotrace.board.Generator
import dittotrace.board.ItemKey
import dittotrace.board.TrackArc
import dittotrace.board.constraints.withOthersFollowing
import dittotrace.drawing.Figure
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DragKindsTest {
    private val bench = Bench()

    private fun text() = BoardText(bench.nextId(), StyledText("A", TextFormat(Point(MM, MM))), Point.ZERO, Layer.FRONT_SILK)

    private fun dragged(items: List<BoardItem>) = bench.board.dragged(items.map(bench::key)).map { bench.board.items[it.handle] }

    @Test
    fun theRouterDragsTracksAndFootprintsOfABoard() {
        val arc = TrackArc(bench.nextId(), at(0, 0), at(10, 10), at(20, 0), 1000, Layer.FRONT_COPPER)
        val footprint = bench.footprint(listOf(Point.ZERO))
        for (item in listOf(bench.track(at(0, 0), at(10, 0)), arc, footprint)) assertEquals(DragKind.ROUTED, item.dragKind())
        assertEquals(DragKind.ROUTED, footprint.pads[0].dragKind(isPart = true))
    }

    @Test
    fun nothingIsRoutedInAFootprintThatIsEdited() {
        val footprint = bench.footprint(listOf(Point.ZERO))
        assertEquals(DragKind.RIGID, footprint.pads[0].dragKind(isInEditor = true))
        assertEquals(DragKind.FIXED, footprint.dragKind(isInEditor = true))
        assertEquals(DragKind.FIXED, bench.track(at(0, 0), at(10, 0)).dragKind(isInEditor = true))
    }

    @Test
    fun shapesWithStraightSidesChangeTheirForm() {
        val ellipse = Figure.Ellipse(Point.ZERO, MM, MM / 2)
        val reshaped = listOf(
            Figure.Segment(at(0, 0), at(1, 0)),
            Figure.Polygon(outlineOf(SQUARE)),
            Figure.Rectangle(at(0, 0), at(1, 1)),
            ellipse,
            ellipse.copy(startAngle = Angle.ZERO, endAngle = Angle.QUARTER),
        )
        val rigid = listOf(
            Figure.Arc.through(at(0, 0), at(1, 1), at(2, 0)),
            Figure.Circle(Point.ZERO, 5),
            Figure.Bezier(at(0, 0), at(1, 1), at(2, 1), at(3, 0)),
        )
        for (figure in reshaped) assertEquals(DragKind.RESHAPED, bench.shape(figure).dragKind(), "$figure")
        for (figure in rigid) assertEquals(DragKind.RIGID, bench.shape(figure).dragKind(), "$figure")
    }

    @Test
    fun constraintsDoNotKeepAShapeFromChanging() {
        val held = bench.line(at(0, 0), at(1, 0))
        val measured = bench.line(at(0, 0), at(1, 0))
        val listed = bench.line(at(0, 0), at(1, 0))
        val free = bench.line(at(0, 0), at(1, 0))
        bench.constrain(Constraint.Kind.HORIZONTAL, Constraint.Member(held.id))
        bench.put(Constraint(bench.nextId(), Constraint.Kind.HORIZONTAL, listOf(Constraint.Member(measured.id)), isDriving = false))
        bench.constrain(Constraint.Kind.PARALLEL, Constraint.Member(listed.id), Constraint.Member(Uuid.NIL))
        for (line in listOf(held, measured, listed)) assertTrue(bench.board.isConstrained(line.id))
        assertFalse(bench.board.isConstrained(free.id))
        for (line in listOf(held, measured, listed, free)) assertEquals(DragKind.RESHAPED, line.dragKind())
    }

    @Test
    fun constraintsInFootprintsAreFound() {
        val line = Bench().line(at(0, 0), at(1, 0))
        val constraint = Constraint(Uuid(7, 7), Constraint.Kind.VERTICAL, listOf(Constraint.Member(line.id)))
        bench.put(bench.footprint(emptyList(), listOf(line)).copy(id = Uuid(7, 8), constraints = listOf(constraint)))
        assertTrue(bench.board.isConstrained(line.id))
        assertEquals(DragKind.RESHAPED, line.dragKind(isInEditor = true))
    }

    @Test
    fun partsOfFootprintsOnABoardAreRigid() {
        val dimension = Dimension(bench.nextId(), Dimension.Aligned(), at(0, 0), at(1, 0), text())
        for (item in listOf(bench.line(at(0, 0), at(1, 0)), bench.zone(SQUARE), dimension)) {
            assertEquals(DragKind.RIGID, item.dragKind(isPart = true))
            assertEquals(DragKind.RESHAPED, item.dragKind(isInEditor = true))
        }
    }

    @Test
    fun textsAndMarksAreRigid() {
        assertEquals(DragKind.RIGID, text().dragKind())
        assertEquals(DragKind.RIGID, AlignmentTarget(bench.nextId(), Point.ZERO, Layer.EDGE_CUTS).dragKind())
    }

    @Test
    fun allDimensionsChangeTheirForm() {
        val kinds =
            listOf(Dimension.Aligned(), Dimension.Orthogonal(), Dimension.Center, Dimension.Radial(), Dimension.Leader())
        for (kind in kinds) assertEquals(DragKind.RESHAPED, Dimension(bench.nextId(), kind, at(0, 0), at(1, 0), text()).dragKind())
    }

    @Test
    fun onlyKnownGeneratorsAreDragged() {
        assertEquals(DragKind.RIGID, bench.generator(Generator.TUNING_PATTERN).dragKind())
        assertEquals(DragKind.RIGID, bench.generator(Generator.VIA_STACK).dragKind())
        assertEquals(DragKind.RESHAPED, bench.generator(Generator.VIA_STITCH).dragKind())
        assertEquals(DragKind.FIXED, bench.generator("future_generator").dragKind())
        assertEquals(DragKind.FIXED, bench.group(emptyList()).dragKind())
    }

    @Test
    fun groupsGiveWayToTheirMembersOnceAndInOrder() {
        val (a, b, c, d) = List(4) { bench.line(at(it, 0), at(it, 1)) }
        val inner = bench.group(listOf(c))
        val outer = bench.group(listOf(b, inner))
        assertEquals(listOf(a, b, c, d), dragged(listOf(a, outer, d)))
        assertEquals(listOf(b, c), dragged(listOf(outer, inner)))
        assertEquals(listOf(c, b), dragged(listOf(inner, outer)))
        assertEquals(listOf(b, c), dragged(listOf(b, outer)))
    }

    @Test
    fun generatorsKeepTheirMembers() {
        val track = bench.track(at(0, 0), at(10, 0))
        val pattern = bench.generator(Generator.TUNING_PATTERN, members = listOf(track.id))
        val unknown = bench.generator("future_generator")
        val group = bench.group(listOf(unknown, track))
        assertEquals(listOf<BoardItem>(pattern), dragged(listOf(pattern)))
        assertEquals(listOf<BoardItem>(unknown, track), dragged(listOf(group)))
    }

    @Test
    fun partsGoWithTheirFootprint() {
        val field = FootprintField(FootprintField.REFERENCE, text())
        val footprint = bench.change(bench.footprint(listOf(Point.ZERO))) { it.copy(fields = listOf(field)) }
        val line = bench.line(at(0, 0), at(1, 0))
        val group = bench.group(listOf(footprint))
        val whole = bench.key(footprint)
        val reference = ItemKey(whole.handle, ItemKey.Part.FIELD, 0)
        val pad = ItemKey(whole.handle, ItemKey.Part.PAD, 0)
        val board = bench.board
        assertEquals(listOf(whole, bench.key(line)), board.dragged(listOf(reference, pad, whole, bench.key(line))))
        assertEquals(listOf(reference, bench.key(line)), board.dragged(listOf(reference, bench.key(line))))
        assertEquals(listOf(whole), board.dragged(listOf(reference, bench.key(group))))
    }

    @Test
    fun whatIsTiedToAMovedLineFollowsIt() {
        val moved = bench.line(at(0, 0), at(100, 0))
        val follower = bench.line(at(100, 0), at(300, 50))
        val ends = listOf(Constraint.Member(moved.id, Constraint.Anchor.END), Constraint.Member(follower.id, Constraint.Anchor.START))
        bench.constrain(Constraint.Kind.COINCIDENT, ends[0], ends[1])
        bench.change(moved) { it.copy(graphic = it.graphic.copy(figure = Figure.Segment(at(10, 10), at(110, 10)))) }
        val solution = assertNotNull(bench.board.withOthersFollowing(setOf(moved.id)))
        val now = (solution.board.items[bench.handle(follower)] as BoardShape).figure as Figure.Segment
        assertTrue((now.start - at(110, 10)).length <= 5000)
        assertEquals(setOf(follower.id), solution.changed)
    }
}
