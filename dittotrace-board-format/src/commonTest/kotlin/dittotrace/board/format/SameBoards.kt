package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardLayers
import dittotrace.board.Conductor
import dittotrace.board.Footprint
import dittotrace.board.Net
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.testkit.kicadFile

internal fun kicadBoard(path: String): Board = readBoard(kicadFile("$path.kicad_pcb")).value

/** This board with only what its file can hold so far. */
internal fun Board.held(): Board = Board(
    items.edited {
        items.forEach { handle, item ->
            when (item) {
                is TrackSegment -> if (item.end < item.start) set(handle, item.copy(start = item.end, end = item.start))
                is TrackArc -> if (item.end < item.start) set(handle, item.copy(start = item.end, end = item.start))
                is Conductor, is Zone, is Footprint -> {}
                else -> remove(handle)
            }
        }
    },
    nets.edited { nets.table.handles.forEach { set(it, Net(nets.name(it))) } },
    BoardLayers(enabled = layers.enabled),
    hasOldTeardrops = hasOldTeardrops,
)

/** What KiCad's files say of the board but for ids, item by item, in an order that no id has a part in. */
private fun Board.said(): List<String> {
    val text = writeBoard(held()).decodeToString()
    val lines = text.lineSequence().filterNot { line -> DROPPED.any { line.trimStart().startsWith(it) } }
    return blocks(lines.map { it.replace(ID, "id").replace("(angle -180)", "(angle 180)") }.toList(), "\t")
}

private val DROPPED = listOf("(uuid ")
private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

/** The lists in [lines] that are indented by [indent], each with the lists in it in order. */
private fun blocks(lines: List<String>, indent: String): List<String> {
    val blocks = ArrayList<List<String>>()
    var block = ArrayList<String>()
    for (line in lines) {
        block += line
        if (line == "$indent)" || (line.startsWith("$indent(") && line.endsWith(")"))) {
            blocks += block
            block = ArrayList()
        }
    }
    return blocks.map { rows ->
        val inner = if (rows.size > 2 &&
            rows[0].startsWith("\t(footprint")
        ) {
            blocks(rows.subList(1, rows.size - 1), "$indent\t")
        } else {
            rows.drop(1)
        }
        rows[0] + inner.joinToString("\n", "\n")
    }.sorted()
}

/** What is in only one of two boards, with `-` for the first and `+` for the second. */
internal fun differences(first: Board, second: Board): List<String> {
    val before = first.said().groupingBy { it }.eachCount()
    val after = second.said().groupingBy { it }.eachCount()
    return before.filter { (after[it.key] ?: 0) < it.value }.keys.map { "- $it" } +
        after.filter { (before[it.key] ?: 0) < it.value }.keys.map { "+ $it" }
}

/** The board as it is after it was saved and opened. */
internal fun saved(board: Board): OpenedFile {
    val shelf = FootprintShelf().updated(mapOf("main" to board))
    val files = writeBoardFiles(board, "main", shelf)
    return readBoardFiles(files.board, "main", FootprintShelf.of(shelf.toByteArrays()), files.copper)
}
