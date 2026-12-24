package dittotrace.work

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicIntArray
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.decrementAndFetchAt
import kotlin.concurrent.atomics.fetchAndIncrement

/** How many threads work is spread over at most. */
expect val threadCount: Int

/** Runs [work] on [count] threads at once, this one among them, and returns when all are done. It may run less often than that. */
internal expect fun runOnThreads(count: Int, work: () -> Unit)

/** Lets this thread sleep for a moment while others work. */
internal expect fun rest()

/**
 * Calls [action] once for each number below [count], in no order and on several threads. Each thread gets a [state] of its own.
 * What [action] does for one number must not depend on what it does for another.
 */
@OptIn(ExperimentalAtomicApi::class)
fun <S> forEachInParallel(count: Int, state: () -> S, action: (S, Int) -> Unit) {
    val threads = minOf(threadCount, count)
    if (threads <= 1) {
        if (count > 0) state().let { own -> repeat(count) { action(own, it) } }
        return
    }
    val next = AtomicInt(0)
    val failure = AtomicReference<Throwable?>(null)
    runOnThreads(threads) {
        runCatching {
            var i = next.fetchAndIncrement()
            if (i < count) {
                val own = state()
                while (i < count && failure.load() == null) {
                    action(own, i)
                    i = next.fetchAndIncrement()
                }
            }
        }.onFailure { failure.compareAndSet(null, it) }
    }
    failure.load()?.let { throw it }
}

/** What [change] gives for each number below [count], in their order. */
fun <S, T : Any> mapInParallel(count: Int, state: () -> S, change: (S, Int) -> T): List<T> {
    val results = MutableList<T?>(count) { null }
    forEachInParallel(count, state) { own, i -> results[i] = change(own, i) }
    return results.requireNoNulls()
}

fun <T : Any> mapInParallel(count: Int, change: (Int) -> T): List<T> = mapInParallel(count, {}) { _, i -> change(i) }

/**
 * What [change] gives for each number below [count], where the work for a number waits for that of the numbers in its [needs].
 * The results of those are what [change] can ask for. Lower numbers go first where there is a choice.
 */
@OptIn(ExperimentalAtomicApi::class)
fun <S, T : Any> mapInParallel(count: Int, needs: List<IntArray>, state: () -> S, change: (S, Int, (Int) -> T) -> T): List<T> {
    val results = MutableList<T?>(count) { null }
    val done = { i: Int -> checkNotNull(results[i]) }
    val waiters = List(count) { ArrayList<Int>() }
    needs.forEachIndexed { i, before -> for (k in before) waiters[k] += i }
    // How many needs of each number are left; TAKEN once a thread works on it.
    val left = AtomicIntArray(IntArray(count) { needs[it].size })
    val unfinished = AtomicInt(count)
    val failure = AtomicReference<Throwable?>(null)
    val work = {
        runCatching {
            val own by lazy(LazyThreadSafetyMode.NONE, state)
            var firstOpen = 0
            while (unfinished.load() > 0 && failure.load() == null) {
                while (firstOpen < count && left.loadAt(firstOpen) == TAKEN) firstOpen++
                val i = (firstOpen until count).firstOrNull { left.loadAt(it) == 0 && left.compareAndSetAt(it, 0, TAKEN) }
                if (i == null) {
                    if (firstOpen == count) break
                    rest()
                } else {
                    results[i] = change(own, i, done)
                    for (waiter in waiters[i]) left.decrementAndFetchAt(waiter)
                    unfinished.decrementAndFetch()
                }
            }
        }.onFailure { failure.compareAndSet(null, it) }
        Unit
    }
    if (count > 0) runOnThreads(minOf(threadCount, count), work)
    failure.load()?.let { throw it }
    return results.requireNoNulls()
}

private const val TAKEN = -1
