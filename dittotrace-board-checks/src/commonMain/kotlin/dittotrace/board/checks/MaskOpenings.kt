package dittotrace.board.checks

import dittotrace.board.LayerItem
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.drawing.Fill
import dittotrace.drawing.area
import dittotrace.drawing.shapes
import dittotrace.geometry.Arc
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.model.Layer
import kotlin.math.max
import kotlin.math.min

internal val Layer.isMask: Boolean get() = this == Layer.FRONT_MASK || this == Layer.BACK_MASK

/** The openings that items make in the solder mask, by the rules that [judge] knows. */
internal class MaskOpenings(private val scope: CheckScope, private val judge: Judge) {
    /** How much further than its copper the opening of [item] in the [mask] goes. */
    fun growth(item: PlacedItem, mask: Layer): Int {
        val copper = if (mask == Layer.FRONT_MASK) Layer.FRONT_COPPER else Layer.BACK_COPPER
        return when (item) {
            is PadItem -> {
                val size = item.item.stack.shape(copper).size
                if (item.item.layers.copper.isEmpty()) 0 else max(wanted(item, mask), -min(size.x, size.y) / 2)
            }
            is ViaItem -> max(wanted(item, item.item.first), -item.item.width(item.item.first) / 2)
            is TrackItem -> max(wanted(item, item.item.layer), -item.item.width / 2)
            is DrawnItem -> {
                val graphic = (item.form as? GraphicForm)?.graphic ?: return 0
                val wanted = wanted(item, item.layer)
                if (graphic.fill.kind == Fill.Kind.NONE) max(wanted, -graphic.stroke.width / 2) else wanted
            }
            else -> 0
        }
    }

    private fun wanted(item: PlacedItem, layer: Layer): Int = judge.verdict(ConstraintKind.MASK_EXPANSION, item, null, layer).let {
        if (it.hasWanted) it.wanted else scope.board.setup.maskExpansion
    }

    /** What [item] leaves open in the [mask]. */
    fun shape(item: PlacedItem, mask: Layer): Shape? {
        if (!scope.hasRing(item, mask)) return item.hole
        if (item is DrawnItem && !item.layer.isCopper) return item.shape(mask)
        val growth = growth(item, mask)
        if (growth == 0) return item.shape(mask)
        return when (item) {
            is PadItem -> CompoundShape(
                item.placed.area(mask, growth, scope.settings.maxError, ErrorSide.OUTSIDE).polygons.map { SimplePolygon(it.outline) },
            )
            is ViaItem -> Disc(item.item.at, item.item.width(mask) / 2 + growth)
            is TrackItem -> item.item.widened(2 * growth)
            is DrawnItem -> (item.form as? GraphicForm)?.graphic?.let {
                CompoundShape(it.copy(stroke = it.stroke.copy(width = it.stroke.width + 2 * growth)).shapes(scope.settings.maxError))
            } ?: item.shape(mask)
            else -> item.shape(mask)
        }
    }

    private fun Track.widened(by: Int): Shape = when (this) {
        is TrackSegment -> ThickSegment(start, end, width + by)
        is TrackArc -> Arc(start, mid, end, width + by)
    }
}

private val DrawnItem.layer: Layer get() = (item as? LayerItem)?.layer ?: Layer.UNDEFINED
