package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.Zone
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid

internal const val MM = 1_000_000

/** A place given in micrometres. */
internal fun at(x: Int, y: Int) = Point(x * 1000, y * 1000)

internal fun outlineOf(points: List<Point>) = Polyline(PointList.of(points), closed = true)

internal val SQUARE = listOf(at(0, 0), at(100, 0), at(100, 100), at(0, 100))

/** A board that items are put on. */
internal class Bench(var board: Board = Board()) {
    private var count = 1L

    fun nextId() = Uuid(1, count++)

    fun view() = BoardView(BoardTexts(board, StillWorld))

    fun book() = RuleBook(BoardFacts(view()))

    fun <T : BoardItem> put(item: T): T = item.also { board = board.edited { add(it) } }

    fun shape(figure: Figure, layer: Layer = Layer.FRONT_SILK): BoardShape =
        put(BoardShape(nextId(), Graphic(figure, Stroke(10_000)), layer))

    fun line(from: Point, to: Point, layer: Layer = Layer.FRONT_SILK): BoardShape = shape(Figure.Segment(from, to), layer)

    fun arc(from: Point, mid: Point, to: Point): BoardShape = shape(Figure.Arc.through(from, mid, to))

    fun polygon(points: List<Point>): BoardShape = shape(Figure.Polygon(outlineOf(points)))

    fun zone(points: List<Point>, hole: List<Point>? = null): Zone =
        put(Zone(nextId(), Polygon(listOfNotNull(points, hole).mapTo(mutableListOf(), ::outlineOf)), LayerSet.of(Layer.FRONT_COPPER)))

    fun track(from: Point, to: Point): TrackSegment = put(TrackSegment(nextId(), from, to, 250_000, Layer.FRONT_COPPER))

    fun footprint(pads: List<Point>, drawings: List<BoardShape> = emptyList(), at: Point = Point.ZERO): Footprint {
        val stack = PadStack(PadShape(size = Point(MM, MM)))
        val own = pads.mapIndexed { i, pad -> Pad(nextId(), "$i", Pad.Kind.SURFACE, pad, stack, LayerSet.of(Layer.FRONT_COPPER)) }
        return put(Footprint(nextId(), LibraryId("", ""), Layer.FRONT_COPPER, Transform(at), pads = own, drawings = drawings))
    }

    fun group(members: List<BoardItem>): Group = put(Group(nextId(), "", members.map { it.id }))

    fun generator(type: String, values: Map<String, Generator.Value> = emptyMap(), members: List<Uuid> = emptyList()): Generator =
        put(Generator(nextId(), type, "", Layer.FRONT_COPPER, values, members = members))

    fun constrain(kind: Constraint.Kind, vararg members: Constraint.Member): Constraint = put(Constraint(nextId(), kind, members.toList()))

    fun handle(item: BoardItem): Int = board.handles.getValue(item.id)

    fun key(item: BoardItem) = ItemKey(handle(item))

    /** Changes [item] as it is on the board now. */
    fun <T : BoardItem> change(item: T, change: (T) -> T): T = change(item).also { new -> board = board.edited { set(handle(item), new) } }
}

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}
