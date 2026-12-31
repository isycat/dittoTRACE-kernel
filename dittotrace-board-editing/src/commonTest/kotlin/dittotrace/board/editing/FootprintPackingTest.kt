package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.SchematicOrigin
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MM = 1_000_000

class FootprintPackingTest {
    private val random = Random(3)
    private val sheets = List(3) { Uuid.random(random) }

    private fun part(width: Int, height: Int, sheet: Int = 0, isLocked: Boolean = false): Footprint {
        val stack = PadStack(PadShape(PadShape.Kind.RECTANGLE, Point(width * MM, height * MM)))
        val at = Point(random.nextInt(50 * MM), random.nextInt(50 * MM))
        val pad = Pad(Uuid.random(random), "1", Pad.Kind.SURFACE, Point.ZERO, stack, LayerSet.of(Layer.FRONT_COPPER))
        val path = UuidPath(listOf(sheets[sheet], Uuid.random(random)))
        return Footprint(
            Uuid.random(random),
            LibraryId("", ""),
            Layer.FRONT_COPPER,
            Transform(at),
            pads = listOf(pad),
            origin = SchematicOrigin(path),
            isLocked = isLocked,
        )
    }

    private fun view(board: Board) = BoardView(BoardTexts(board, StillWorld))

    private fun boxes(board: Board): List<Box> =
        view(board).let { view -> board.items.handles.map { (view[ItemKey(it)] as FootprintItem).form.boxWithoutTexts } }

    private fun packed(parts: List<Footprint>, gaps: FootprintGaps = FootprintGaps()): List<Box> {
        val board = Board().edited { parts.forEach(::add) }
        return boxes(view(board).withPacked(parts.map { it.id }, Point(10 * MM, 20 * MM), gaps))
    }

    @Test
    fun footprintsAreClearOfEachOther() {
        val parts = List(40) { part(1 + it % 5, 1 + it % 3, it % 3) }
        val boxes = packed(parts)
        val wide = boxes.map { it.inflated(MM / 2 - 1) }
        for (i in wide.indices) for (j in 0..<i) assertTrue(!wide[i].intersects(wide[j]), "$i, $j")
        val whole = boxes.reduce(Box::merged)
        assertEquals(Point(10 * MM, 20 * MM), whole.origin)
        assertTrue(whole.width < 40L * MM && whole.height < 40L * MM, "$whole")
        val sheets = boxes.indices.groupBy { it % 3 }.values.map { all -> all.map(boxes::get).reduce(Box::merged) }
        for (i in sheets.indices) for (j in 0..<i) assertTrue(!sheets[i].intersects(sheets[j]), "$sheets")
    }

    @Test
    fun alikeOnesStandInRowsAndLockedOnesStay() {
        val row = packed(List(4) { part(1, 2) })
        assertEquals(List(4) { Point((10 + 2 * it) * MM, 20 * MM) }, row.map { it.origin })
        val block = packed(List(12) { part(1, 1) })
        assertEquals(12, block.map { it.origin }.toSet().size)
        assertEquals(7L * MM to 5L * MM, block.reduce(Box::merged).let { maxOf(it.width, it.height) to minOf(it.width, it.height) })
        val locked = part(1, 1, isLocked = true)
        val before = boxes(Board().edited { add(locked) })
        assertEquals(before[0], packed(listOf(locked, part(2, 2)))[0])
    }
}
