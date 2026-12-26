package dittotrace.board.checks

import dittotrace.work.Progress
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Hears how far work on several threads is. */
@OptIn(ExperimentalAtomicApi::class)
internal class Heard : Progress {
    private val calls = AtomicInt(0)
    private val last = AtomicReference(0.0)

    override fun report(done: Double) {
        assertTrue(done in 0.0..1.0)
        calls.incrementAndFetch()
        last.store(done)
    }

    fun assertWhole(leastCalls: Int) {
        assertEquals(1.0, last.load())
        assertTrue(calls.load() >= leastCalls, "${calls.load()} calls")
    }
}
