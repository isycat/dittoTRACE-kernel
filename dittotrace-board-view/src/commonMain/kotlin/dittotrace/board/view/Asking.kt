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

/** What the texts of an item can read differently for, though the item is the same. */
internal enum class Asking {
    /** Their variables stand for something in the item itself, or in what the board says of itself. */
    BOARD,

    /** They name nets, too. */
    NETS,

    /** They name other footprints, or what they name is only known once it is filled in. */
    FOOTPRINTS,
}

/** What the texts of the item ask about, the widest; null where they have no variables. */
internal fun BoardItem.asking(): Asking? = when (this) {
    is BoardText -> asking(content.text)
    is BoardTextBox -> asking(content.text)
    is BoardTable -> body.asking()
    is GeneratedTable -> body.asking()
    is Barcode -> asking(text)
    is Dimension -> value.let { style -> widest(listOf(style.prefix, style.override.orEmpty(), style.suffix), ::asking) }
    is Footprint -> maxOf(widest(fields) { asking(it.value) }, widest(drawings) { it.asking() }, nullsFirst())
    else -> null
}

private fun TableBody.asking(): Asking? = widest(cells) { asking(it.box.content.text) }

private inline fun <T> widest(all: List<T>, asking: (T) -> Asking?): Asking? =
    all.fold(null as Asking?) { widest, one -> maxOf(widest, asking(one), nullsFirst()) }

private fun asking(text: String): Asking? = when {
    !VariableText.hasVariables(text) -> null
    ':' in text || NESTED.containsMatchIn(text) -> Asking.FOOTPRINTS
    "NET_" in text -> Asking.NETS
    else -> Asking.BOARD
}

private val NESTED = Regex("\\$\\{[^}]*\\$\\{")
