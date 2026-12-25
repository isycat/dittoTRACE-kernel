package dittotrace.board.view

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.LocalGrid
import dittotrace.board.TableBody
import dittotrace.drawing.Graphic
import dittotrace.drawing.addTo
import dittotrace.drawing.box
import dittotrace.drawing.shapes
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Shape
import dittotrace.geometry.normalized
import dittotrace.model.Layer

/** A line or an area. */
class GraphicForm(val graphic: Graphic) : Form {
    override val box: Box = graphic.box

    override val shape: Shape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        graphic.shapes(FINE_ERROR).let {
            it.singleOrNull()
                ?: CompoundShape(it)
        }
    }

    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) = graphic.addTo(target, clearance, error, side)
}

/** What [drawing] covers. It is on the board, or a part of [footprint] placed where that has it. */
fun BoardTexts.form(drawing: BoardDrawing, footprint: Footprint? = null): Form? = when (drawing) {
    is BoardShape -> GraphicForm(drawing.graphic)
    is BoardText -> textForm(drawing, shown(drawing.content.text, drawing.layer, footprint))
    is BoardTextBox -> TextBoxForm(drawing, shown(drawing.content.text, drawing.layer, footprint), fonts)
    is BoardTable -> tableForm(drawing.body, drawing.layer)
    is GeneratedTable -> tableForm(drawing.body, drawing.layer)
    is Dimension -> DimensionForm(drawing, unit, fonts) { shown(it, drawing.layer, footprint) }
    is Barcode -> BarcodeForm(drawing, shown(drawing.text, drawing.layer, footprint), fonts, drawing.layer.isBack)
    is BoardPicture -> PictureForm(drawing)
    is AlignmentTarget -> formOf(drawing)
    is DrillMap, is LocalGrid -> null
}

/** What a [text] covers that reads [shown]. */
fun BoardTexts.textForm(text: BoardText, shown: String): TextForm {
    val format = text.content.format.let { it.copy(angle = it.angle.normalized()) }
    return TextForm(shown, text.at, format, fonts, text.drawn, text.isKnockout)
}

private fun BoardTexts.tableForm(body: TableBody, layer: Layer): TableForm {
    val cells = body.cells.mapIndexed { i, cell ->
        val text = shownInCell(cell.box.content.text, layer, i / body.columnCount, i % body.columnCount)
        TextBoxForm(cell.box, text, fonts)
    }
    return TableForm(body, cells)
}
