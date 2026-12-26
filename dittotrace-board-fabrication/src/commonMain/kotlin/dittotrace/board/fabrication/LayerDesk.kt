package dittotrace.board.fabrication

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardView
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.gerber.GerberWriter
import dittotrace.model.Layer

/** What is at hand while a [layer] of a board is drawn. */
internal class LayerDesk(val book: RuleBook, val layer: Layer, val options: PlotOptions, val writer: GerberWriter) {
    val facts: BoardFacts get() = book.facts
    val view: BoardView get() = facts.view
    val margins: Margins = Margins(book)
    val error: Int get() = book.settings.maxError
    val shapes: ShapePlot = ShapePlot(writer, options.dashes, error)
    val isFabrication: Boolean get() = layer == Layer.FRONT_FABRICATION || layer == Layer.BACK_FABRICATION

    /** The net of an item for its attributes: empty where it is on none. */
    fun netName(item: PlacedItem): String = facts.netName(item.net)

    fun isFitted(footprint: FootprintItem): Boolean = Footprint.Attribute.NOT_FITTED !in footprint.item.inVariant(facts.variant)

    /** Whether the options let this text of a footprint show. */
    fun shows(text: DrawnItem): Boolean = when (text.sourceText) {
        REFERENCE_VARIABLE -> options.showsReferences
        VALUE_VARIABLE -> options.showsValues
        else -> true
    }

    fun isHidden(footprint: FootprintItem): Boolean = isFabrication && options.unfitted.isHidden && !isFitted(footprint)
}

/** The text as it was typed, with its variables. */
private val DrawnItem.sourceText: String? get() = (item as? BoardText)?.content?.text

/** Whether the text stands for the reference of its footprint. */
internal val DrawnItem.isReference: Boolean get() = sourceText == REFERENCE_VARIABLE

private const val REFERENCE_VARIABLE = "\${REFERENCE}"
private const val VALUE_VARIABLE = "\${VALUE}"
