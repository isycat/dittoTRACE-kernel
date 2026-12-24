package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.TurnOver
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.flipped
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class BoardReportTest {
    /** Changes of a kind that a user makes, chosen by [random]. */
    private fun edited(board: Board, random: Random): Board {
        val handles = board.items.handles
        val handle = handles[random.nextInt(handles.size)]
        val item = board.items[handle]
        val way = Point(random.nextInt(-MM, MM), random.nextInt(-MM, MM))
        val changed: BoardItem? = if (random.nextInt(4) == 0) {
            null
        } else {
            when (item) {
                is TrackSegment -> if (random.nextBoolean()) item.copy(end = item.end + way) else item.copy(width = item.width * 2)
                is TrackArc -> item.copy(start = item.start + way, mid = item.mid + way, end = item.end + way)
                is Via -> if (random.nextBoolean()) {
                    item.copy(
                        at = item.at + way,
                    )
                } else {
                    item.copy(net = random.nextInt(board.nets.table.handles.size))
                }
                is Footprint -> if (random.nextInt(3) == 0) {
                    item.flipped(item.at, TurnOver(Flip.LEFT_RIGHT, board.layers.enabled.copper.size))
                } else {
                    item.copy(transform = item.transform.copy(offset = item.at + way))
                }
                is Zone -> item.copy(outline = item.outline?.map { it.moved(way) }, fills = item.fills.filterKeys { random.nextBoolean() })
                is BoardShape -> item.copy(graphic = item.graphic.moved(way))
                is BoardText -> item.copy(at = item.at + way)
                else -> null
            }
        }
        return board.edited { if (changed == null) remove(handle) else set(handle, changed) }
    }

    /** What was found without the rules themselves, which are others in each book. */
    private fun BoardReport.plain(): List<Violation> = violations.map { it.copy(rule = null) }

    private fun List<Violation>.shown() = take(3).joinToString { "${it.check} ${it.text} ${it.items} ${it.at} ${it.layer}" }

    /** Edits a board again and again, and checks each time that the report made from the last one says what a new one does. */
    private fun checkEdits(case: KicadCase, steps: Int) {
        val random = Random(SEED)
        var last = case.book()
        var report = last.report()
        repeat(steps) { step ->
            last = last.after(edited(last.facts.board, random))
            report = report.after(last)
            val whole = case.book(last.facts.board).report().plain()
            val found = report.plain()
            assertEquals("", whole.minus(found.toSet()).shown(), "missing after step $step")
            assertEquals("", found.minus(whole.toSet()).shown(), "too many after step $step")
            assertEquals(whole, found, "after step $step")
        }
    }

    @Test
    fun aReportAfterEditsIsThatOfTheWholeBoard() = checkEdits(KicadCase("qa/data/pcbnew/issue22536", "pro", "dru"), 25)

    @Test
    fun soItIsWhereRulesAskForMoreThanTheItems() = checkEdits(KicadCase("qa/data/pcbnew/issue22010/issue22010", "pro", "dru"), 25)

    @Test
    fun soItIsWithCreepage() = checkEdits(KicadCase("qa/data/pcbnew/creepage/creepage", "pro", "dru"), 25)

    @Test
    fun soItIsWithLengthsAndPairs() = checkEdits(KicadCase("qa/data/pcbnew/skew_within_diff_pairs_drc", "pro", "dru"), 25)

    private companion object {
        const val SEED = 5
    }
}
