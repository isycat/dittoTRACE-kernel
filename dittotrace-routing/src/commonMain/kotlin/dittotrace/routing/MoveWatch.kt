package dittotrace.routing

import dittotrace.work.Progress

/**
 * Tells [progress] how far a move of the route under way is. How many stages a move takes shows only on the way, so each stage takes
 * a share of what is left: what is told never goes back, and is what is done at least of the longest that the move can take.
 */
internal class MoveWatch(private val progress: Progress) {
    private var told = 0.0
    private var from = 0.0
    private var length = 0.0
    private var isWithin = false

    /** Does the [work] of a stage that takes [share] of what is left. It says how much of itself is done. A stage within it counts as its work. */
    fun <T> stage(share: Double, work: ((Double) -> Unit) -> T): T {
        if (isWithin) return work { }
        isWithin = true
        length = (1 - from) * share
        try {
            return work { tell(from + length * it.coerceIn(0.0, 1.0)) }
        } finally {
            isWithin = false
            from += length
            tell(from)
        }
    }

    private fun tell(done: Double) {
        if (done < told + LEAST_STEP) return
        told = done
        progress.report(done)
    }

    companion object {
        /** Walking around things is over soon next to moving them away. */
        const val WALK_SHARE: Double = 0.05
        const val SHOVE_SHARE: Double = 0.7
        private const val LEAST_STEP = 0.005
    }
}

/** Does [work] as a stage of the move under way, if someone wants to know how far that is. */
internal fun <T> World.watched(share: Double, work: ((Double) -> Unit) -> T): T {
    val watch = root.watch ?: return work { }
    return watch.stage(share, work)
}
