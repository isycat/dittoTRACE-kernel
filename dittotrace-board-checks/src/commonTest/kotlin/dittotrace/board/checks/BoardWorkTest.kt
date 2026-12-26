package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.moved
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Counts what is done anew after an edit, which must not grow with the board. */
class BoardWorkTest {
    private val firstPart = Uuid.random(Random(1))

    /** A board of [count] by [count] tiles 10 mm apart, each with two parts that a track joins. */
    private fun tiles(count: Int): RuleBook {
        val random = Random(2)
        fun part(x: Int, y: Int, net: Int, id: Uuid = Uuid.random(random)) =
            "(footprint \"P\" (layer \"F.Cu\") (uuid \"$id\") (at $x $y) (fp_line (start -1 -1) (end 1 -1) (stroke (width 0.1)) " +
                "(layer \"F.SilkS\")) (pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\") (net \"N$net\")))"
        val items = buildList {
            val end = 10 * count
            add("(gr_rect (start -5 -5) (end $end $end) (stroke (width 0.1)) (fill no) (layer \"Edge.Cuts\"))")
            for (tile in 0 until count * count) {
                val x = 10 * (tile % count)
                val y = 10 * (tile / count)
                add(if (tile == 0) part(x, y, tile, firstPart) else part(x, y, tile))
                add(part(x + 4, y, tile))
                add(
                    "(segment (start $x $y) (end ${x + 4} $y) (width 0.25) (layer \"F.Cu\") (net \"N$tile\") (uuid \"${Uuid.random(
                        random,
                    )}\"))",
                )
            }
        }
        return book(items.joinToString(" "))
    }

    private fun Board.withFirstPartMoved(): Board =
        handles.getValue(firstPart).let { handle -> edited { set(handle, (items[handle] as Footprint).moved(Point(MM / 10, 0))) } }

    @Test
    fun anEditIsCheckedWithoutTheRestOfTheBoard() {
        val (small, large) = listOf(5, 15).map { count ->
            val book = tiles(count)
            val whole = book.report()
            val after = whole.after(book.after(book.board.withFirstPartMoved()))
            whole.work to after.work
        }
        assertTrue(large.first.items > 8 * small.first.items, "$large")
        assertEquals(small.second, large.second)
        assertTrue(small.second.items < small.first.items / 5, "$small")
        assertEquals(1, small.second.nets)
    }

    @Test
    fun onlyWhatAnEditTouchesIsPlacedAndJoinedAnew() {
        val before = tiles(8)
        val nets = before.facts.connectivity.value
        val after = before.after(before.board.withFirstPartMoved())
        val placed = ArrayList<Int>()
        after.facts.view.changesSince(before.facts.view) { handle, _, _ -> placed += handle }
        assertEquals(listOf(after.board.handles.getValue(firstPart)), placed)
        val joined = after.facts.connectivity.value
        val changed = ArrayList<String>()
        joined.forEachChangedNet(nets) { changed += after.board.nets.name(it) }
        assertEquals(listOf("N0"), changed)
        for (handle in after.board.items.handles) {
            val (old, new) = nets.nodesOfItem(handle) to joined.nodesOfItem(handle)
            for (i in new.indices) if (handle in placed) assertNotSame(old[i], new[i]) else assertSame(old[i], new[i])
        }
    }

    @Test
    fun anEditOfALargeBoardIsCheckedWithLittleWork() {
        val case = KicadCase("issue25458_garland/issue25458_garland")
        val book = case.book()
        val whole = book.report()
        val part = book.board.all<Footprint>().last()
        val moved = book.board.edited { set(book.board.handles.getValue(part.id), part.moved(Point(MM / 10, 0))) }
        val after = whole.after(book.after(moved))
        assertTrue(after.work.items < whole.work.items / 10, "${after.work} of ${whole.work}")
        assertTrue(after.work.nets < whole.work.nets / 10, "${after.work} of ${whole.work}")
    }
}
