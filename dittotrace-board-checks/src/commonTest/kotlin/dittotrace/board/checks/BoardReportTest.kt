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
import dittotrace.work.Stopped
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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
    private fun checkEdits(case: KicadCase, steps: Int, rules: String? = case.rules) {
        val random = Random(SEED)
        var last = case.book(rules = rules)
        var report = last.report()
        repeat(steps) { step ->
            last = last.after(edited(last.facts.board, random))
            report = report.after(last)
            val whole = case.book(last.facts.board, rules).report().plain()
            val found = report.plain()
            assertEquals("", whole.minus(found.toSet()).shown(), "missing after step $step")
            assertEquals("", found.minus(whole.toSet()).shown(), "too many after step $step")
            assertEquals(whole, found, "after step $step")
        }
    }

    @Test
    fun aReportAfterEditsIsThatOfTheWholeBoard() = checkEdits(KicadCase("issue22536"), 25)

    @Test
    fun soItIsWhereRulesAskForMoreThanTheItems() = checkEdits(KicadCase("issue22010/issue22010"), 25)

    @Test
    fun soItIsWithCreepage() = checkEdits(KicadCase("creepage/creepage"), 25)

    @Test
    fun soItIsWithLengthsAndPairs() = checkEdits(KicadCase("skew_within_diff_pairs_drc"), 25)

    @Test
    fun soItIsWhereThingsOfAKindKeepAwayFromAllOthers() {
        val rules = "(version 1)" +
            "(rule vias (condition \"A.Type == 'Via' && A.NetName != B.NetName\") (constraint physical_clearance (min 0.8mm)))" +
            "(rule zones (condition \"B.Type == 'Track' && A.Type == 'Zone'\") (constraint physical_clearance (min 1mm)))"
        val case = KicadCase("issue24312/issue24312")
        val ruled = case.book(rules = rules).report().violations.mapNotNull { it.rule?.name }
        assertTrue(ruled.containsAll(listOf("vias", "zones")))
        checkEdits(case, 40, rules)
    }

    @Test
    fun soItIsWhereRulesAskWhatFootprintsAndAreasAreNear() {
        val rules = "(version 1)" +
            "(rule parts (condition \"A.Type == 'Track' && A.intersectsCourtyard('*')\") (constraint track_width (min 9mm)))" +
            "(rule areas (condition \"A.Type == 'Via' && A.intersectsArea('*')\") (constraint via_diameter (min 9mm)))"
        val case = KicadCase("issue24312/issue24312")
        val ruled = case.book(rules = rules).report().violations.mapNotNull { it.rule?.name }
        assertTrue(ruled.containsAll(listOf("parts", "areas")))
        checkEdits(case, 40, rules)
    }

    @Test
    fun aCheckTellsHowFarItIsAndCanBeStopped() {
        val book = kicadBook("issue22010/issue22010")
        val report = Heard().let { heard -> BoardReport.of(book, progress = heard).also { heard.assertWhole(20) } }
        assertFailsWith<Stopped> { BoardReport.of(book, stop = { true }) }
        val later = book.after(edited(book.facts.board, Random(1)))
        assertFailsWith<Stopped> { report.after(later, stop = { true }) }
        val heard = Heard()
        assertEquals(BoardReport.of(later).plain(), report.after(later, progress = heard).plain())
        heard.assertWhole(3)
    }

    private companion object {
        const val SEED = 5
    }
}
