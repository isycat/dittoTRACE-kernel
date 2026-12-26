package dittotrace.bench

import dittotrace.autorouting.AutoRouter
import dittotrace.board.Generator
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.Via
import dittotrace.board.length
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.BoardSurroundings
import dittotrace.board.rules.RuleBook
import dittotrace.board.zones.ZoneFiller
import dittotrace.files.usualDrawingSheet
import kotlin.random.Random
import kotlin.time.measureTimedValue

/** Takes all tracks and vias off boards, routes them again, and says what came of it. */
fun routeAgain(names: List<String>) {
    for (it in names) if ('=' in it) dittotrace.autorouting.Tuning.v[it.substringBefore('=')] = it.substringAfter('=').toDouble()
    for (name in names.filter { '=' !in it }) {
        val design = BOARDS.find { it.name == name } ?: Design(name.substringAfterLast('/'), name)
        val opened = design.openedBoard().rules
        val board = opened.facts.board
        val bare = board.edited {
            board.items.forEach { handle, item -> if (item is Track || item is TrackArc || item is Via || item is Generator) remove(handle) }
        }
        val filled = opened.after(ZoneFiller(opened.after(bare)).fill().board)
        val surroundings = BoardSurroundings(usualDrawingSheet())
        fun faults(book: RuleBook) = BoardReport.of(book, surroundings).violations.filter { it.exclusion == null }.groupingBy { it.check }.eachCount()
        val before = faults(filled)
        val (result, time) = measureTimedValue { AutoRouter(filled, random = Random(1)).run() }
        val refilled = filled.after(ZoneFiller(filled.after(result.board)).fill().board)
        val after = faults(refilled)
        fun sum(b: dittotrace.board.Board) =
            "tracks ${b.all<Track>().size} vias ${b.all<Via>().size} length ${b.all<Track>().sumOf { it.length }.toLong() / 1_000_000} mm"
        println("== $name: ${time.inWholeMilliseconds} ms; wanted ${result.wanted}, open ${result.open}, faults before ${before.values.sum()}, gaps left ${refilled.facts.connectivity.value.gapCount}")
        println("   by hand: ${sum(board)}, gaps ${opened.facts.connectivity.value.gapCount}; now: ${sum(result.board)}")
        println("   new faults: " + (after.keys).filter { (after[it] ?: 0) > (before[it] ?: 0) }.associateWith { after.getValue(it) - (before[it] ?: 0) })
    }
}
