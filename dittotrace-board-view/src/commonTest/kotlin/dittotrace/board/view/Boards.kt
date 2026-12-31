package dittotrace.board.view

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.expressions.Surroundings

internal const val MM = 1_000_000

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** A board of what [items] says in the words of a board file. */
internal fun board(items: String): Board = readBoard(
    "(kicad_pcb (version 20260101) (generator \"test\") (layers (0 \"F.Cu\" signal) (2 \"B.Cu\" signal)) $items)".encodeToByteArray(),
).value

internal fun view(items: String, project: BoardProject = BoardProject()): BoardView = BoardView(texts(board(items), project))

internal fun texts(board: Board, project: BoardProject = BoardProject(), variant: String = ""): BoardTexts =
    BoardTexts(board, StillWorld, project, variant)

internal fun line(layer: String, x1: Double, y1: Double, x2: Double, y2: Double, width: Double = 0.1): String =
    "(gr_line (start $x1 $y1) (end $x2 $y2) (stroke (width $width) (type solid)) (layer \"$layer\"))"

internal fun footprint(reference: String, value: String, items: String = "", at: String = "0 0"): String =
    "(footprint \"L:F\" (layer \"F.Cu\") (at $at) (property \"Reference\" \"$reference\" (at 0 0 0) (layer \"F.SilkS\"))" +
        " (property \"Value\" \"$value\" (at 0 0 0) (layer \"F.Fab\")) $items)"
