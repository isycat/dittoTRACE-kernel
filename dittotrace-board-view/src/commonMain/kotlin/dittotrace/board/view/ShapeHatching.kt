package dittotrace.board.view

import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.ItemKey
import dittotrace.drawing.Hatching
import dittotrace.drawing.hatching
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.simplify
import dittotrace.model.Layer

/** How the shape at [key] is hatched: around the texts and shapes on its layer, and on a courtyard layer around other courtyards. */
fun BoardView.hatching(key: ItemKey): Hatching? {
    val item = get(key) as? DrawnItem ?: return null
    val graphic = (item.form as? GraphicForm)?.graphic ?: return null
    if (!graphic.fill.kind.isHatched) return null
    val layer = item.layers.single() ?: return null
    val spacing = graphic.stroke.width * LINES_APART
    val holes = holes(item, layer, spacing / 2)
    holes.simplify()
    return graphic.hatching(graphic.stroke.width, spacing, COARSE_ERROR, holes)
}

/** What is left out of the hatching of [item], texts with a [space] around them. */
private fun BoardView.holes(item: DrawnItem, layer: Layer, space: Int): PolygonSet {
    val holes = PolygonSet()
    forEach(layer, item.box) { other ->
        if (other !== item && other is DrawnItem && other.isLeftOut) {
            val margin = if (other.item is BoardTextBox) 0 else space
            other.addTo(holes, layer, margin, COARSE_ERROR, ErrorSide.OUTSIDE)
        }
    }
    if (layer == Layer.FRONT_COURTYARD || layer == Layer.BACK_COURTYARD) {
        forEachFootprint(layer, item.box) { footprint ->
            if (footprint !== item.parent) holes.add(footprint.form.run { if (layer.isFront) frontCourtyard else backCourtyard }.area)
        }
    }
    return holes
}

/** Hatch lines are ten times as far apart as they are wide. */
private const val LINES_APART = 10

/** Whether hatching goes around the item. Of a footprint that are its shapes and the fields that are shown. */
private val DrawnItem.isLeftOut: Boolean
    get() = when (item) {
        is BoardShape -> true
        is BoardText -> parent == null || (key.part == ItemKey.Part.FIELD && isVisible)
        is BoardTextBox -> parent == null
        else -> false
    }
