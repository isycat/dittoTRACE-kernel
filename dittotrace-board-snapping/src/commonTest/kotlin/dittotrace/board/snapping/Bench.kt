package dittotrace.board.snapping

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.snapping.EvenGrid
import dittotrace.snapping.SnapRange

internal const val MM = 1_000_000

/** A place given in hundredths of a millimetre. */
internal fun at(x: Int, y: Int) = Point(x * 10_000, y * 10_000)

/** A board seen at a scale where things are snapped to from 0.6 mm away. */
internal class Bench(var board: Board = Board()) {
    val grid = EvenGrid(Point(MM, MM))
    val range = SnapRange.of(PIXEL, MM)
    val free = SnapRange.of(PIXEL)

    fun view() = BoardView(BoardTexts(board, StillWorld))

    fun <T : BoardItem> put(item: T): T = item.also { board = board.edited { add(it) } }

    fun line(from: Point, to: Point, layer: Layer = Layer.FRONT_SILK): BoardShape =
        put(BoardShape(nextId(), Graphic(Figure.Segment(from, to), Stroke(100_000)), layer))

    fun track(from: Point, to: Point, layer: Layer = Layer.FRONT_COPPER): TrackSegment =
        put(TrackSegment(nextId(), from, to, 250_000, layer))

    fun footprint(pads: List<Point>, layer: Layer = Layer.FRONT_COPPER, at: Point = pads.first()): Footprint {
        val stack = PadStack(PadShape(size = Point(MM, MM)))
        val placed = pads.mapIndexed { i, pad -> Pad(nextId(), "$i", Pad.Kind.SURFACE, pad - at, stack, LayerSet.of(layer)) }
        return put(Footprint(nextId(), LibraryId("", ""), layer, Transform(at), pads = placed))
    }

    fun key(item: BoardItem) = ItemKey(board.handles.getValue(item.id))

    fun nextId() = Uuid(1, count++)

    private var count = 1L

    private companion object {
        const val PIXEL = 24_000.0
    }
}

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}
