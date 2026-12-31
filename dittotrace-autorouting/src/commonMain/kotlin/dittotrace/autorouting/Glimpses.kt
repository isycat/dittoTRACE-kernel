package dittotrace.autorouting

import dittotrace.board.Board
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** What a pass under way would come to if it ended now: a [board] with what has room beside the rest, and how many joints are [open]. */
internal class Glimpse(val board: Board, val open: Int, val vias: Int)

/**
 * Shows [hear] now and then what is laid so far. To [make] a glimpse takes time, so the longer that takes the rarer they are, and all of
 * them together take hardly any of the whole.
 */
internal class Glimpses(private val make: () -> Glimpse, private val hear: (Glimpse) -> Unit) {
    private var last = TimeSource.Monotonic.markNow()
    private var pause: Duration = Duration.ZERO

    /** Whether anything is to be shown. */
    var isOn: Boolean = true

    /** Has to be asked where no net is just being changed. */
    fun showIfDue() {
        if (!isOn || last.elapsedNow() < pause) return
        val start = TimeSource.Monotonic.markNow()
        hear(make())
        last = TimeSource.Monotonic.markNow()
        pause = maxOf(LEAST_PAUSE, start.elapsedNow() * SHARE)
    }

    private companion object {
        val LEAST_PAUSE = 500.milliseconds

        /** Of so much time, one part at most goes into glimpses. */
        const val SHARE = 50
    }
}
