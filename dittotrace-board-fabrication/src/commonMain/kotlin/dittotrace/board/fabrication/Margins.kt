package dittotrace.board.fabrication

import dittotrace.board.BoardShape
import dittotrace.board.PadShape
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.Fill
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Layer

/** How much larger than its copper what an item leaves open in the solder mask is, and how much paste goes on it. */
internal class Margins(private val book: RuleBook) {
    private val setup = book.facts.board.setup
    private val judge = Judge(book)
    private val hasPasteRule = book.has(ConstraintKind.PASTE_MARGIN)
    private val hasPasteRatioRule = book.has(ConstraintKind.PASTE_MARGIN_RATIO)

    /** How much further than its copper the opening of [item] in the mask goes on every side. */
    fun mask(item: PlacedItem, layer: Layer): Int = when (val own = item.item) {
        is Via -> maxOf(maskMargin(item, own.first), -own.width(own.first) / 2)
        is Track -> maxOf(maskMargin(item, own.layer), -own.width / 2)
        is BoardShape -> maskMargin(item, own.layer).let {
            if (own.graphic.fill.kind == Fill.Kind.NONE || own.graphic.fill.kind.isHatched) maxOf(it, -own.graphic.stroke.width / 2) else it
        }
        else -> if (item is PadItem) maskOfPad(item, layer) else 0
    }

    /** How much larger than its copper [pad] is on [layer] on each side, across and down. */
    fun around(pad: PadItem, layer: Layer): Point = when {
        layer.isSolderMask -> mask(pad, layer).let { Point(it, it) }
        layer == Layer.FRONT_PASTE || layer == Layer.BACK_PASTE -> paste(pad, layer)
        else -> Point.ZERO
    }

    private fun maskMargin(item: PlacedItem, layer: Layer): Int =
        judge.verdict(ConstraintKind.MASK_EXPANSION, item, null, layer).let { if (it.hasWanted) it.wanted else setup.maskExpansion }

    /** A pad without copper is itself the opening, and says how large that is. */
    private fun maskOfPad(pad: PadItem, layer: Layer): Int {
        if (pad.item.layers.copper.isEmpty()) return 0
        val size = pad.placed.size(outerCopper(layer))
        return maxOf(maskMargin(pad, layer), -minOf(size.x, size.y) / 2)
    }

    /** How much larger than the copper of [pad] its paste on [layer] is on each side, across and down. */
    private fun paste(pad: PadItem, layer: Layer): Point {
        if (pad.item.layers.copper.isEmpty()) return Point.ZERO
        val size = pad.placed.size(outerCopper(layer))
        val margin = pasteMargin(pad, layer)
        val ratio = pasteRatio(pad, layer)
        val wanted = Point(margin + (size.x * ratio).rounded(), margin + (size.y * ratio).rounded())
        if (pad.item.stack.shape(layer).kind == PadShape.Kind.CUSTOM) return wanted
        return Point(maxOf(wanted.x, -size.x / 2), maxOf(wanted.y, -size.y / 2))
    }

    private fun pasteMargin(pad: PadItem, layer: Layer): Int {
        val ruled = if (hasPasteRule) judge.verdict(ConstraintKind.PASTE_MARGIN, pad, null, layer) else null
        if (ruled?.hasWanted == true) return ruled.wanted
        return pad.item.pasteMargin ?: pad.footprint?.overrides?.pasteMargin ?: setup.pasteMargin
    }

    private fun pasteRatio(pad: PadItem, layer: Layer): Double {
        val ruled = if (hasPasteRatioRule) judge.verdict(ConstraintKind.PASTE_MARGIN_RATIO, pad, null, layer) else null
        if (ruled?.hasWanted == true) return ruled.wanted / THOUSAND
        return pad.item.pasteMarginRatio ?: pad.footprint?.overrides?.pasteMarginRatio ?: setup.pasteMarginRatio
    }

    private fun outerCopper(layer: Layer) = if (layer.isBack) Layer.BACK_COPPER else Layer.FRONT_COPPER

    private companion object {
        const val THOUSAND = 1000.0
    }
}
