package dittotrace.autorouting

import dittotrace.routing.LayerRange

/** What makes one way better than another. A step to the next place along a row costs [Costs.STEP]. */
internal class Costs(
    /** What a via costs. */
    val via: Int,
    /** For each layer, what a step across the direction costs that tracks there have for the most part, on top. */
    val across: IntArray,
    /** For each layer whether its tracks are to go up and down for the most part. */
    val isUpright: BooleanArray,
    /** For each layer whether tracks can go along it. On others they can only end, at planes. */
    val isOpen: BooleanArray,
    /** For each layer what each step there costs on top. */
    val extra: IntArray,
) {
    val layers: LayerRange get() = LayerRange.of(0, isOpen.size - 1)

    companion object {
        const val STEP = 10
        const val DIAGONAL = 14
        const val EIGHTH_TURN = 4
        const val QUARTER_TURN = 14

        /** No single step costs more than this. */
        const val MOST = 16_000
    }
}

/** How much routes that are in each other's way put up with it. */
internal class Pressure(
    /** What a place costs on top that another net uses. */
    val present: Int,
    /** Whether no such place may be used at all. */
    val isHard: Boolean,
)
