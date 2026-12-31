package dittotrace.board.handles

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Generator
import dittotrace.board.LocalGrid
import dittotrace.board.Zone
import dittotrace.board.view.Form
import dittotrace.board.view.PictureForm
import dittotrace.board.view.TextBoxForm
import dittotrace.geometry.Point
import dittotrace.handles.ArcHold
import dittotrace.handles.ItemHandles
import dittotrace.handles.OutlineHandles
import dittotrace.handles.PictureHandles
import dittotrace.handles.handles

/** The least length of a side, a thousandth of an inch. */
internal const val LEAST_SIDE = 25_400

/**
 * The handles of this item, null where it has none. [form] is how the item is drawn, which a text box and a picture need to be given
 * a size.
 */
fun BoardItem.handles(form: Form? = null, hold: ArcHold = ArcHold.CENTER): ItemHandles<BoardItem>? = when (this) {
    is BoardShape -> figure.handles(LEAST_SIDE, hold) { copy(graphic = graphic.copy(figure = it)) }
    is Zone -> outline?.let { polygon -> OutlineHandles(polygon.contours) { copy(outline = it, isFilled = false, fills = emptyMap()) } }
    is Generator -> stitchedOutline()
    is Dimension -> DimensionHandles(this)
    is BoardTextBox -> boxHandles(form as? TextBoxForm)
    is Barcode -> boxHandles()
    is LocalGrid -> GridHandles(this)
    is BoardPicture -> (form as? PictureForm)?.let { handles(it.size) }
    else -> null
}

private fun BoardPicture.handles(size: Point) =
    PictureHandles(at, size, rotation, LEAST_SIDE) { at, rotation, ratio -> copy(at = at, rotation = rotation, scale = scale * ratio) }
