package dittotrace.work

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Lets only so much work go on at once that all of it together needs no more than [most], such as places in memory. However many threads
 * there are, that is as much as it takes. Work that needs more than that goes on alone.
 *
 * Nothing that has its room already may ask for more of it, as it would wait for itself.
 */
@OptIn(ExperimentalAtomicApi::class)
class Room(private val most: Long) {
    private val taken = AtomicLong(0)

    /** What [work] gives, which needs so much of the room, as soon as there is that much. Until then this thread helps others. */
    fun <T> with(need: Long, work: () -> T): T {
        val own = need.coerceIn(0, most)
        val patience = Patience()
        while (!take(own)) help(patience)
        try {
            return work()
        } finally {
            taken.fetchAndAdd(-own)
            wakeUp()
        }
    }

    private fun take(own: Long): Boolean {
        while (true) {
            val now = taken.load()
            if (now + own > most) return false
            if (taken.compareAndSet(now, now + own)) return true
        }
    }
}
