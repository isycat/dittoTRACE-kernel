package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.TrackSegment
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.find
import dittotrace.board.moved
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportTextTest {
    private val boards = listOf("issue5854", "issue7267", "issue16566", "issue18878", "reverse_via", "issue19325/issue19325")

    /** The same things under other handles, as another program has them that was given the file of a board with some edits. */
    private fun Board.renumbered(): Board = readBoard(writeBoard(shuffled())).value

    private fun Board.shuffled(): Board = edited {
        val all = ArrayList<Int>()
        this@shuffled.items.forEach { handle, _ -> all += handle }
        for (handle in all.take(all.size / 2)) {
            val item = this[handle]
            remove(handle)
            add(item)
        }
    }

    /** What can be compared between two programs, by the ids of things. */
    private fun BoardReport.told(): List<String> = violations.map {
        "${it.check} ${it.severity} ${it.text} ${it.ids} ${it.items.map { key ->
            book.facts.board.items.find(key)?.id
        }} ${it.at} ${it.layer} " +
            "${it.span} ${it.rule?.name} ${it.isExcluded}"
    }.sorted()

    private fun RuleBook.withATrackMoved(): RuleBook {
        var first: Pair<Int, TrackSegment>? = null
        facts.board.items.forEach { handle, item -> if (first == null && item is TrackSegment) first = handle to item }
        val (handle, track) = first ?: return this
        return after(facts.board.edited { set(handle, track.moved(Point(MM, 0))) })
    }

    @Test
    fun anotherProgramHasTheSameFaultsFromTheText() {
        for (name in boards) {
            val here = kicadBook(name).report()
            val there = BoardReport.read(kicadBook(name) { it.renumbered() }, here.toText())
            assertTrue(here.violations.isNotEmpty(), name)
            assertEquals(here.told(), there.told(), name)
            assertEquals(here.work, there.work)
        }
    }

    @Test
    fun itGoesOnFromTheTextAfterAnEdit() {
        for (name in boards) {
            val book = kicadBook(name) { it.renumbered() }
            val known = BoardReport.read(book, kicadBook(name).report().toText())
            val later = book.withATrackMoved()
            assertTrue(known.isKnownFor(later))
            assertEquals(later.report().told(), known.after(later).told(), name)
        }
    }
}
