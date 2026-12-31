package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LiningTest {
    private val random = Random(1)

    private fun block(left: Int, top: Int, width: Int, height: Int, isLocked: Boolean = false) = BoardShape(
        Uuid.random(random),
        Graphic(Figure.Rectangle(Point(left, top), Point(left + width, top + height)), Stroke(0)),
        Layer.FRONT_SILK,
        isLocked = isLocked,
    )

    private fun view(vararg items: BoardItem) = BoardView(BoardTexts(Board().edited { items.forEach(::add) }, StillWorld))

    private fun Board.boxes() = all<BoardShape>().map { it.figure.box() }.toList()

    private fun keys(vararg handles: Int) = handles.map(::ItemKey)

    @Test
    fun itemsGoToTheFarthestOfThem() {
        val view = view(block(0, 0, 10, 10), block(20, 30, 30, 40), block(100, 5, 20, 2))
        fun after(edge: Edge) = view.withAligned(keys(0, 1, 2), edge).boxes()
        assertEquals(listOf(0, 0, 0), after(Edge.LEFT).map { it.left })
        assertEquals(listOf(120, 120, 120), after(Edge.RIGHT).map { it.right })
        assertEquals(listOf(5, 5, 5), after(Edge.CENTER).map { it.center.x })
        assertEquals(listOf(0, 0, 0), after(Edge.TOP).map { it.top })
        assertEquals(listOf(70, 70, 70), after(Edge.BOTTOM).map { it.bottom })
        assertEquals(listOf(5, 5, 5), after(Edge.MIDDLE).map { it.center.y })
        assertEquals(view.board.boxes().map { it.top }, after(Edge.LEFT).map { it.top })
    }

    @Test
    fun theItemPointedAtOrLockedStays() {
        val view = view(block(0, 0, 10, 10), block(20, 30, 30, 40), block(100, 5, 20, 2, isLocked = true))
        assertEquals(listOf(20, 20), view.withAligned(keys(0, 1), Edge.LEFT, Point(25, 40)).boxes().map { it.left }.take(2))
        assertEquals(listOf(100, 100, 100), view.withAligned(keys(0, 1, 2), Edge.LEFT, Point(25, 40)).boxes().map { it.left })
    }

    @Test
    fun aGroupMovesAsOne() {
        val members = listOf(block(20, 30, 30, 40), block(60, 10, 10, 10))
        val view = view(block(0, 0, 10, 10), members[0], members[1], Group(Uuid.random(random), "", members.map { it.id }))
        assertEquals(listOf(0, 0, 40), view.withAligned(keys(0, 3), Edge.LEFT).boxes().map { it.left })
        assertEquals(listOf(0, 0, 40), view.withAligned(keys(0, 1, 3), Edge.LEFT).boxes().map { it.left })
    }

    @Test
    fun aDrawingInATurnedFootprintIsAligned() {
        val frame = Transform(Point(100, 100), Angle.QUARTER)
        val footprint = Footprint(
            Uuid.random(random),
            LibraryId("", ""),
            Layer.FRONT_COPPER,
            frame,
            drawings = listOf(block(0, 0, 10, 20)),
        )
        val view = view(footprint, block(0, 0, 10, 10))
        val key = ItemKey(0, ItemKey.Part.DRAWING, 0)
        val after = view.of(view.withAligned(listOf(key, ItemKey(1)), Edge.TOP))
        assertEquals(view[key]!!.box.left to 0, after[key]!!.box.left to after[key]!!.box.top)
    }

    @Test
    fun itemsAreSpreadBetweenTheOuterTwo() {
        val view = view(block(0, 0, 10, 10), block(90, 0, 10, 10), block(15, 0, 30, 10), block(12, 0, 10, 10))
        assertEquals(listOf(0, 90, 47, 23), view.withSpread(keys(0, 1, 2, 3), true, Spread.GAPS).boxes().map { it.left })
        assertEquals(listOf(5, 95, 65, 35), view.withSpread(keys(0, 1, 2, 3), true, Spread.CENTERS).boxes().map { it.center.x })
        assertEquals(view.board.boxes(), view.withSpread(keys(0, 1), true, Spread.GAPS).boxes())
    }
}
