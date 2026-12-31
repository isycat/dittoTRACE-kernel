package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile

internal const val MM = 1_000_000

/** One of the boards that KiCad is tested with. */
internal fun kicadBoard(name: String): Board = readBoard(kicadFile("qa/data/pcbnew/$name.kicad_pcb")).value

internal fun kicadFootprint(path: String): Footprint = readFootprint(kicadFile("qa/data/$path.kicad_mod")).value

internal fun boardOf(vararg items: BoardItem): Board = Board().edited { items.forEach { add(it) } }

internal fun saved(board: Board): Board = readBoard(writeBoard(board)).value

internal fun saved(footprint: Footprint): Footprint = readFootprint(writeFootprint(footprint)).value

internal inline fun <reified T : BoardItem> Board.only(): T = all<T>().single()

internal fun Board.item(id: String): BoardItem = items[handles.getValue(checkNotNull(Uuid.parse(id)))]

/** A board file of version [version] with [content], on two copper layers. */
internal fun boardText(content: String, version: Int = 20260513): String =
    """(kicad_pcb (version $version) (generator "test") (general (thickness 1.6)) (paper "A4")
        (layers (0 "F.Cu" signal) (31 "B.Cu" signal)) $content)"""

internal fun readText(text: String): Board = readBoard(text.encodeToByteArray()).value
