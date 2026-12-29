package dittotrace.autorouting

/** What makes one way better than another. A step to the next place along a row costs [Costs.STEP]. */
internal class Costs(
    /** What a via costs. */
    val via: Int,
    /** What a step along a row and one along a column cost on each layer. */
    steps: List<Pair<Int, Int>>,
    /** For each layer whether tracks can go along it. On others they can only end, at planes. */
    val isOpen: BooleanArray,
    /** What a search takes each step to cost that is still ahead: with more than [STEP] it is faster, but misses some short ways. */
    val stepAhead: Int,
) {
    /** What a step costs on each layer in each direction, in eighths of a turn from up. */
    val step: Array<IntArray> = Array(steps.size) { layer ->
        val (along, up) = steps[layer]
        val slanted = minOf(along, up) + DIAGONAL - STEP
        IntArray(DIRECTIONS) { way ->
            when {
                way % 2 == 1 -> slanted
                way % (DIRECTIONS / 2) == 0 -> up
                else -> along
            }
        }
    }

    /** What the step costs that leads [by] so many places further on [layer], where each row has [width] of them. */
    fun along(layer: Int, by: Int, width: Int): Int {
        val across = if (by == width || by == -width) 0 else 1
        val isSlanted = across == 1 && by != 1 && by != -1
        return step[layer][if (isSlanted) 1 else across * (DIRECTIONS / QUARTERS)]
    }

    companion object {
        const val STEP = 10
        const val DIAGONAL = 14
        const val HASTY_STEP = 15
        private const val DIRECTIONS = 8
        private const val QUARTERS = 4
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
    /** How much of what places cost others a net pays, in percent. Those that need the shortest way pay little, so that others make way. */
    val share: Int = WHOLE,
    val look: Look = Look.FIRST,
) {
    /** The pressure on a net that pays this [share]. */
    fun shared(share: Int): Pressure = if (share == WHOLE) this else Pressure(present * share / WHOLE, isHard, share, look)

    /** Which way is wanted. */
    enum class Look {
        /** One that is found soon, with narrow tracks where wide ones were often in the way of others. */
        FIRST,

        /** One that is found soon too, but with narrow tracks only where wide ones have no room now. */
        BETTER,

        /** The very cheapest, however many places have to be looked at for it. */
        BEST,
    }

    companion object {
        const val WHOLE = 100
    }
}
