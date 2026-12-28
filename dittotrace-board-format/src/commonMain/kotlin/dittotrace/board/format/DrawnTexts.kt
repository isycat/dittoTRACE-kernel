package dittotrace.board.format

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.DrawnText
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody

/** This drawing with what [change] makes of the outlines of each of its texts, one after the other. */
internal fun BoardDrawing.withDrawnTexts(change: (DrawnText?) -> DrawnText?): BoardDrawing = when (this) {
    is BoardText -> withDrawnText(change)
    is BoardTextBox -> withDrawnText(change)
    is BoardTable -> copy(body = body.withDrawnTexts(change))
    is GeneratedTable -> copy(body = body.withDrawnTexts(change))
    is Dimension -> copy(text = text.withDrawnText(change))
    else -> this
}

private fun BoardText.withDrawnText(change: (DrawnText?) -> DrawnText?): BoardText {
    val after = change(drawn)
    return if (after === drawn) this else copy(drawn = after)
}

private fun BoardTextBox.withDrawnText(change: (DrawnText?) -> DrawnText?): BoardTextBox {
    val after = change(drawn)
    return if (after === drawn) this else copy(drawn = after)
}

private fun TableBody.withDrawnTexts(change: (DrawnText?) -> DrawnText?): TableBody =
    copy(cells = cells.map { it.copy(box = it.box.withDrawnText(change)) })

/** The outlines of the texts of a part whose drawings are in the order of its file. */
internal fun Footprint.withDrawnTexts(change: (DrawnText?) -> DrawnText?): Footprint = copy(
    fields = fields.map { it.copy(text = it.text.withDrawnText(change)) },
    drawings = drawings.map { it.withDrawnTexts(change) },
)
