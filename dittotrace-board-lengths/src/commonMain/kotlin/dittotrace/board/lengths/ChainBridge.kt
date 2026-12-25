package dittotrace.board.lengths

import dittotrace.board.view.PadItem
import dittotrace.geometry.toReal

/** A part that joins two nets of a chain, from pad [a] to pad [b] of it. */
class ChainBridge(val a: PadItem, val b: PadItem) {
    val length: Double get() = (a.placed.at.toReal() - b.placed.at.toReal()).length
}

/** The parts between nets of a chain of nets that has these [pads]. */
fun chainBridges(pads: List<PadItem>): List<ChainBridge> = pads.groupBy { it.key.handle }.values.flatMap { own ->
    own.flatMapIndexed { i, a -> own.drop(i + 1).filter { it.net != a.net }.map { ChainBridge(a, it) } }
}

/** How much the parts add to the length of a chain: for each the farthest that two of its pads are apart. */
fun List<ChainBridge>.totalLength(): Double = groupBy { it.a.key.handle }.values.sumOf { of -> of.maxOf { it.length } }
