package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.files.readBoard
import dittotrace.board.moved
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.files.with
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertTrue

internal const val MM = 1_000_000

/** A point in millimetres. */
internal fun at(x: Number, y: Number): Point = Point((x.toDouble() * MM).rounded(), (y.toDouble() * MM).rounded())

internal val Uuid.whole get() = Constraint.Member(this)
internal val Uuid.start get() = Constraint.Member(this, Constraint.Anchor.START)
internal val Uuid.end get() = Constraint.Member(this, Constraint.Anchor.END)
internal val Uuid.center get() = Constraint.Member(this, Constraint.Anchor.CENTER)

internal fun Uuid.corner(index: Int) = Constraint.Member(this, Constraint.Anchor.VERTEX, index)

internal fun assertNear(expected: Point, actual: Point, distance: Int = 1000) =
    assertTrue((actual - expected).toReal().length <= distance, "$actual is not within $distance of $expected")

internal fun assertNear(expected: Number, actual: Number, distance: Number = 1000) = assertTrue(
    abs(actual.toDouble() - expected.toDouble()) <= distance.toDouble(),
    "$actual is not within $distance of $expected",
)

/** A board to put shapes and constraints on. */
internal class Bench(var board: Board = Board()) {
    private val random = Random(board.items.size + 1)

    fun add(item: BoardItem): Uuid {
        board = board.edited { add(item) }
        return item.id
    }

    fun shape(figure: Figure, isLocked: Boolean = false): Uuid =
        add(BoardShape(Uuid.random(random), Graphic(figure, Stroke(100_000)), Layer.EDGE_CUTS, isLocked = isLocked))

    fun line(start: Point, end: Point, isLocked: Boolean = false) = shape(Figure.Segment(start, end), isLocked)

    fun circle(center: Point, radius: Number, isLocked: Boolean = false) =
        shape(Figure.Circle(center, (radius.toDouble() * MM).rounded()), isLocked)

    fun arc(start: Point, mid: Point, end: Point) = shape(Figure.Arc.through(start, mid, end))

    fun rectangle(start: Point, end: Point, cornerRadius: Int = 0) = shape(Figure.Rectangle(start, end, cornerRadius))

    fun polygon(points: List<Point>) = shape(Figure.Polygon(Polyline(points, closed = true)))

    fun ellipse(center: Point, large: Number, small: Number, angle: Number, arc: Pair<Number, Number>? = null, isLocked: Boolean = false) =
        shape(
            Figure.Ellipse(
                center,
                (large.toDouble() * MM).rounded(),
                (small.toDouble() * MM).rounded(),
                Angle(angle.toDouble()),
                arc?.first?.let { Angle(it.toDouble()) },
                arc?.second?.let { Angle(it.toDouble()) },
            ),
            isLocked,
        )

    fun dimension(kind: Dimension.Kind, start: Point, end: Point): Uuid {
        val text = BoardText(Uuid.random(random), StyledText("", TextFormat(at(1, 1))), start, Layer.EDGE_CUTS)
        return add(Dimension(Uuid.random(random), kind, start, end, text))
    }

    /** Adds a constraint; [value] in millimetres where it is a length. */
    fun must(kind: Constraint.Kind, vararg members: Constraint.Member, value: Number? = null, isDriving: Boolean = true): Constraint {
        val own = value?.let { if (kind.hasLength) it.toDouble() * MM else it.toDouble() }
        return Constraint(Uuid.random(random), kind, members.toList(), own, isDriving).also { add(it) }
    }

    fun fix(vararg members: Constraint.Member) = members.forEach { must(Constraint.Kind.FIXED_POSITION, it) }

    inline fun <reified T : BoardItem> item(id: Uuid): T = board.items[board.handles.getValue(id)] as T

    inline fun <reified T : Figure> figure(id: Uuid): T = item<BoardShape>(id).figure as T

    fun lineOf(id: Uuid): Figure.Segment = figure(id)

    fun arcOf(id: Uuid): Figure.Arc = figure(id)

    fun circleOf(id: Uuid): Figure.Circle = figure(id)

    fun cornersOf(id: Uuid): List<Point> = item<BoardShape>(id).anchorPoints().map { it.at }

    fun positionOf(member: Constraint.Member): Point = board.positionOf(member)!!

    fun change(id: Uuid, change: (BoardItem) -> BoardItem) {
        val handle = board.handles.getValue(id)
        board = board.edited { set(handle, change(get(handle))) }
    }

    fun change(id: Uuid, figure: Figure) = change(id) { (it as BoardShape).copy(graphic = it.graphic.copy(figure = figure)) }

    fun move(id: Uuid, way: Point) = change(id) { it.moved(way) }

    fun lock(id: Uuid) = change(id) { (it as BoardShape).copy(isLocked = true) }

    fun drag(member: Constraint.Member, to: Point, options: DragOptions = DragOptions()): Solution =
        board.dragged(member, to, options).also { board = it.board }

    fun meet(constraint: Constraint, fixed: Set<Uuid> = emptySet()): Solution = board.withMet(constraint, fixed).also { board = it.board }

    fun model(): ConstraintModel {
        val graph = ConstraintGraph(board)
        val clusters = graph.clusters(graph.ids)
        return ConstraintModel(Cluster(clusters.flatMap { it.items }, clusters.flatMap { it.constraints }))
    }

    /** Meets all constraints; the ids of what moved. */
    fun settle(isSteady: Boolean = false): Set<Uuid> {
        val model = model()
        assertTrue(model.settle(isSteady))
        val changed = LinkedHashSet<Uuid>()
        board = board.with(model, changed)
        return changed
    }
}

internal fun kicadBoard(name: String): Board = readBoard(kicadFile("qa/data/pcbnew/$name.kicad_pcb")).value
