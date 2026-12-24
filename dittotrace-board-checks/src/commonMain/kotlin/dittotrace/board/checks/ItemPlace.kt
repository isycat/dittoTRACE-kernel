package dittotrace.board.checks

import dittotrace.board.view.BarcodeForm
import dittotrace.board.view.DimensionForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TextBoxForm
import dittotrace.board.view.TextForm
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point

/** The point that stands for the item as a whole. */
internal val PlacedItem.place: Point get() = when (this) {
    is TrackItem -> item.start
    is ViaItem -> item.at
    is PadItem -> placed.at
    is ZoneItem -> outline.polygons.firstOrNull()?.outline?.get(0) ?: box.center
    is FootprintItem -> item.at
    is DrawnItem -> when (val form = form) {
        is GraphicForm -> form.graphic.figure.anchor
        is TextForm -> form.at
        is TextBoxForm -> form.corners.first()
        is BarcodeForm -> form.source.at
        is DimensionForm -> form.source.start
        is PictureForm -> form.source.at
        else -> box.center
    }
}
