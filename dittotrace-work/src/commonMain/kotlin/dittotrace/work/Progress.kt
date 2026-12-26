package dittotrace.work

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Hears how much of long work is done, from 0 to 1. The last call of work that is not stopped says 1. Several threads call it,
 * so of two calls that come at once the one with less can be the later one.
 */
fun interface Progress {
    fun report(done: Double)

    companion object {
        val NONE = Progress { }
    }
}

/** Tells [progress] about work of several stages, each of which takes about as long as its number in [weights] says. */
@OptIn(ExperimentalAtomicApi::class)
class Stages(private val progress: Progress, private val weights: List<Int>) {
    private val whole = weights.sum().toDouble()
    private val finished = AtomicInt(0)
    private var start = 0.0
    private var length = 0.0
    private var steps = 1

    private fun startOf(stage: Int): Double = (0 until stage).sumOf { weights[it] } / whole

    /** Begins [stage], which has this many [steps]. No thread may be at work on the one before. */
    fun begin(stage: Int, steps: Int = 1) {
        start = startOf(stage)
        length = weights[stage] / whole
        this.steps = maxOf(steps, 1)
        finished.store(0)
        progress.report(start)
    }

    /** Says that one more step of the stage is done. Reports it if that makes a difference that can be seen. */
    fun step() {
        val now = finished.incrementAndFetch()
        val isSeen = now.toLong() * MOST_REPORTS / steps != (now - 1L) * MOST_REPORTS / steps
        if (isSeen) progress.report(start + length * minOf(now, steps) / steps)
    }

    /** What the work of [stage] can tell about itself, as if it were all there is. */
    fun part(stage: Int): Progress {
        val start = startOf(stage)
        return Progress { progress.report(start + it * weights[stage] / whole) }
    }

    fun end(): Unit = progress.report(1.0)

    private companion object {
        /** How many times a stage reports at most. */
        const val MOST_REPORTS = 200
    }
}
