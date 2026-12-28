package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.drawing.format.FileShelf
import dittotrace.files.embeddedFile
import dittotrace.files.unpacked
import dittotrace.model.Bytes
import dittotrace.model.EmbeddedFiles
import dittotrace.testkit.kicadFile
import dittotrace.yaml.cleaned

internal fun kicadBoard(path: String): Board = readBoard(kicadFile("$path.kicad_pcb")).value

/** This board as its file gives it back: tracks start at their lower ends, parts look the same, and embedded files are packed as this kernel packs them. */
internal fun Board.held(): Board = copy(
    items = items.edited {
        items.forEach { handle, item ->
            when (item) {
                is TrackSegment -> if (item.end < item.start) set(handle, item.copy(start = item.end, end = item.start))
                is TrackArc -> if (item.end < item.start) set(handle, item.copy(start = item.end, end = item.start))
                is Footprint -> {
                    val drawings = item.drawings.map { it.asSeen(canTurn = item.constraints.isEmpty()) }
                    set(handle, item.copy(embedded = item.embedded.packedAgain(), drawings = drawings))
                }

                is Dimension -> set(handle, item.copy(text = item.text.withCleanAngle()))
                else -> {}
            }
        }
    },
    embedded = embedded.packedAgain(),
)

/** Angles are kept to a billionth of a degree. */
private fun BoardText.withCleanAngle(): BoardText =
    copy(content = content.copy(format = content.format.copy(angle = content.format.angle.cleaned())))

private fun EmbeddedFiles.packedAgain(): EmbeddedFiles =
    copy(files = files.mapValues { (name, file) -> file.unpacked()?.let { embeddedFile(name, it, file.kind) } ?: file })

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
internal fun saved(board: Board): OpenedFile = saved(BoardContents(board))

internal fun saved(contents: BoardContents): OpenedFile {
    val shelves = BoardShelves().updated(mapOf("main" to contents.board))
    val files = writeBoardFiles(contents, "main", shelves)
    return readBoardFiles(files.board, "main", shelves.readAgain(), files.copper)
}

/** All files of the shelves. */
internal fun BoardShelves.toByteArrays(): Map<String, ByteArray> =
    footprints.toByteArrays() + files.toByteArrays().mapKeys { "files/${it.key}" }

/** The shelves as a program has them that reads their files. */
internal fun BoardShelves.readAgain(): BoardShelves =
    BoardShelves(FootprintShelf.of(footprints.toByteArrays()), FileShelf(files.toByteArrays().mapValues { Bytes(it.value) }))
