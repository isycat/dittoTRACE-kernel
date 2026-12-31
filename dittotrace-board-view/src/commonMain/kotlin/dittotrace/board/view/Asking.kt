package dittotrace.board.view

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody
import dittotrace.expressions.VariableText

/** Whether a text of the item has variables, whose values can change with other parts of the board. */
internal fun BoardItem.asksAboutOthers(): Boolean = when (this) {
    is BoardText -> VariableText.hasVariables(content.text)
    is BoardTextBox -> VariableText.hasVariables(content.text)
    is BoardTable -> body.asks()
    is GeneratedTable -> body.asks()
    is Barcode -> VariableText.hasVariables(text)
    is Dimension -> value.let { style -> listOf(style.prefix, style.override.orEmpty(), style.suffix).any(VariableText::hasVariables) }
    is Footprint -> fields.any { VariableText.hasVariables(it.value) } || drawings.any { it.asksAboutOthers() }
    else -> false
}

private fun TableBody.asks() = cells.any { VariableText.hasVariables(it.box.content.text) }
