package dittotrace.bench

import dittotrace.autorouting.AutoRouteResult
import dittotrace.autorouting.AutoRouter
import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Generator
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.BoardSurroundings
import dittotrace.board.checks.Violation
import dittotrace.board.files.writeBoard
import dittotrace.board.length
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.zones.ZoneFiller
import dittotrace.files.KicadFormat
import dittotrace.files.usualDrawingSheet
import kotlin.random.Random
import kotlin.time.measureTimedValue

private const val NANOMETRES_PER_MILLIMETRE = 1_000_000
private val surroundings = BoardSurroundings(usualDrawingSheet())

/**
 * Takes all tracks and vias off boards, routes them again, and says what came of it. Among the names of boards `vias` leaves the vias of
 * those after it where they are, `all` leaves their tracks too, and `to=<folder>` writes there what each of them is like then.
 */
fun routeAgain(names: List<String>) {
    var goes: (BoardItem) -> Boolean = { it.isLaid }
    var folder: String? = null
    for (name in names) {
        when {
            name == "vias" -> goes = { it.isLaid && it !is Via }
            name == "all" -> goes = { false }
            name.startsWith("to=") -> folder = name.substringAfter("=")
            else -> routeAgain(BOARDS.find { it.name == name } ?: Design(name.substringAfterLast('/'), name), folder, goes)
        }
    }
}

private fun routeAgain(design: Design, folder: String?, goes: (BoardItem) -> Boolean) {
    val opened = design.openedBoard().rules
    val routed = opened.facts.board
    val bare = routed.edited {
        routed.items.forEach { handle, item -> if (goes(item)) remove(handle) }
    }
    val filled = opened.after(ZoneFiller(opened.after(bare)).fill().board)
    val (result, time) = measureTimedValue { AutoRouter(filled, random = Random(1)).run() }
    println("${design.name}: ${result.wanted - result.open.size} of ${result.wanted} joints in ${time.inWholeMilliseconds} ms")
    println("  before: ${routed.summary}")
    println("  now:    ${result.board.summary}")
    Nearness(filled.after(result.board)).lines().forEach { println("  near:   $it") }
    result.open.forEach { println("  open: ${routed.nets.name(it.net)} from ${it.from.at} to ${it.to.at}, ${it.reason}") }
    result.faults.forEach { println("  known: ${it.check} ${it.severity} ${it.text} at ${it.at}") }
    newFaults(filled, result).forEach { println("  new: ${it.check} ${it.severity} ${it.text} at ${it.at}") }
    if (folder != null) writeWhole("$folder/${design.name}.kicad_pcb", writeBoard(result.board, KicadFormat.KICAD_10))
}

private val BoardItem.isLaid: Boolean get() = this is Track || this is Via || this is Generator

private val Board.summary: String get() {
    val length = all<Track>().sumOf { it.length } / NANOMETRES_PER_MILLIMETRE
    return "${all<Track>().size} tracks, ${all<Via>().size} vias, ${length.toLong()} mm"
}

/** What a check of the whole board finds that it did not find before, but for what is still to be joined. */
private fun newFaults(before: RuleBook, result: AutoRouteResult): List<Violation> {
    val after = before.after(ZoneFiller(before.after(result.board)).fill().board)
    fun faults(book: RuleBook) = BoardReport.of(book, surroundings).violations.filter {
        it.exclusion == null &&
            it.check != BoardCheck.UNCONNECTED
    }
    val known = faults(before).mapTo(HashSet()) { it.check to it.ids.toSet() }
    return faults(after).filter { it.check to it.ids.toSet() !in known }
}
