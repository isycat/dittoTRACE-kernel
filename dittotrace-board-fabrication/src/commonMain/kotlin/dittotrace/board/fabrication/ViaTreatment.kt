package dittotrace.board.fabrication

import dittotrace.board.Via
import dittotrace.board.ViaFinish
import dittotrace.model.Layer

/** Whether the hole is filled, where [usual] is what is done with vias that do not say so. */
internal fun Via.isFilled(usual: ViaFinish): Boolean = stack.isFilled ?: usual.isFilled

/** Whether copper goes over the filled hole. */
internal fun Via.isCapped(usual: ViaFinish): Boolean = stack.isCapped ?: usual.isCapped

/** Whether the via ends on [side], one of the outer layers, and something covers it there. */
internal fun Via.isCovered(side: Layer, usual: ViaFinish): Boolean = if (side == Layer.FRONT_COPPER) {
    first == side && stack.front.isCovered ?: usual.isFrontCovered
} else {
    last == side && stack.back.isCovered ?: usual.isBackCovered
}

/** Whether the via ends on [side], one of the outer layers, and its hole is plugged there. */
internal fun Via.isPlugged(side: Layer, usual: ViaFinish): Boolean = if (side == Layer.FRONT_COPPER) {
    first == side && stack.front.isPlugged ?: usual.isFrontPlugged
} else {
    last == side && stack.back.isPlugged ?: usual.isBackPlugged
}

/** Whether the via ends on [side], one of the outer layers, and the solder mask goes over it there. */
internal fun Via.isMasked(side: Layer, usual: ViaFinish): Boolean = if (side == Layer.FRONT_COPPER) {
    first == side && stack.front.hasMask ?: usual.hasFrontMask
} else {
    last == side && stack.back.hasMask ?: usual.hasBackMask
}
