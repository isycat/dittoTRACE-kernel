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
        val listed = ArrayList<List<dittotrace.board.checks.Violation>>()
        fun faults(book: RuleBook) = BoardReport.of(book, surroundings).violations.filter { it.exclusion == null }.also { listed += it }.groupingBy { it.check }.eachCount()
        val before = faults(filled)
        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        val (result, time) = measureTimedValue { AutoRouter(filled, random = Random(1)) { println("  ${it.stage} open ${it.open} vias ${it.vias} faults ${it.faults} ${mark.elapsedNow().inWholeMilliseconds} ms") }.run() }
        val refilled = filled.after(ZoneFiller(filled.after(result.board)).fill().board)
        val after = faults(refilled)
        fun sum(b: dittotrace.board.Board) =
            "tracks ${b.all<Track>().size} vias ${b.all<Via>().size} length ${b.all<Track>().sumOf { it.length }.toLong() / 1_000_000} mm"
        println("== $name: ${time.inWholeMilliseconds} ms; wanted ${result.wanted}, open ${result.open.size}, faults before ${before.values.sum()}, gaps left ${refilled.facts.connectivity.value.gapCount}")
        println("   by hand: ${sum(board)}, gaps ${opened.facts.connectivity.value.gapCount}; now: ${sum(result.board)}")
        result.open.forEach { println("     open ${board.nets.name(it.net)} ${it.from} ${it.to} ${it.reason}") }
        println("   new faults: " + (after.keys).filter { (after[it] ?: 0) > (before[it] ?: 0) }.associateWith { after.getValue(it) - (before[it] ?: 0) })
        if (dittotrace.autorouting.Tuning["dump", 0.0] > 0) refilled.facts.view.forEach { i ->
            val name = if (i.net > 0) refilled.facts.netName(i.net) else "-"
            for (l in i.layers.toList().filter { it.isCopper && it in refilled.facts.board.layers.enabled }) {
                val s = i.shape(l)
                when (i) {
                    is dittotrace.board.view.TrackItem -> (i.item as? dittotrace.board.TrackSegment)?.let { println("DUMP T ${l} $name ${it.start.x} ${it.start.y} ${it.end.x} ${it.end.y} ${it.width}") }
                    is dittotrace.board.view.ViaItem -> println("DUMP V ${l} $name ${i.box.left} ${i.box.top} ${i.box.right} ${i.box.bottom} 0")
                    is dittotrace.board.view.PadItem -> println("DUMP P ${l} $name ${s!!.box.left} ${s.box.top} ${s.box.right} ${s.box.bottom} 0")
                    else -> Unit
                }
            }
        }
        val old = listed[0].map { listOf(it.check, it.ids.toSet()) }.toSet()
        for ((check, all) in listed[1].filter { listOf(it.check, it.ids.toSet()) !in old }.groupBy { it.check }) {
            if (check.name.startsWith("UNCONN") || check.name.startsWith("SILK")) continue
            for (v in all.take(3)) {
                val what = v.items.joinToString { k -> refilled.facts.view[k]?.let { "${it.item::class.simpleName} net ${refilled.facts.netName(it.net)} own ${it.item.id !in board.handles}" } ?: "?" }
                println("     $check ${v.severity} ${v.text} at ${v.at} ${v.layer}: $what")
            }
        }
    }
}
