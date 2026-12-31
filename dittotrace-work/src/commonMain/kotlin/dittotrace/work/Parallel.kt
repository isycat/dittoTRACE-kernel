package dittotrace.work

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicIntArray
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.decrementAndFetchAt
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.incrementAndFetch

/** How many threads work is spread over at most. */
expect val threadCount: Int

/** Has [work] run on [count] other threads as soon as each is free, and doesn't wait for them. */
internal expect fun startOnThreads(count: Int, work: () -> Unit)

/** What this thread works on together with others, or null while it works on its own. */
internal expect var atWorkOn: Any?

/** Lets this thread sleep for so many [microseconds] while others work, or longer, where threads can't sleep for so little. */
internal expect fun rest(microseconds: Long)

/** Tells threads that [rest] that there may be something for them, where they would sleep for too long else. */
internal expect fun wakeUp()

/** How long a thread rests before it looks for work again: longer each time, so that those at work are not held up. */
internal class Patience {
    private var rests = 0

    fun rest() {
        rest(SHORTEST_REST shl minOf(rests++, LONGER))
    }

    fun renew() {
        rests = 0
    }
}

/** Work within work, with how many threads that had none of their own [help] with it. */
@OptIn(ExperimentalAtomicApi::class)
private class Offer(val work: () -> Unit) {
    val helpers = AtomicInt(0)
}

/**
 * What several threads work on together. A thread only helps with what belongs to its own team: other work may wait for something
 * that this thread is about to finish.
 */
@OptIn(ExperimentalAtomicApi::class)
private class Team {
    /** What a thread in the middle of its work lets others help with. There is room for one at a time. */
    val offered = AtomicReference<Offer?>(null)

    /** How many of the other threads are at work. */
    val others = AtomicInt(0)

    /**
     * What more of them may begin with. It is taken away once it is done, as a thread that is busy elsewhere has this team waiting for it
     * until then, and with it all that the work holds.
     */
    val work = AtomicReference<(() -> Unit)?>(null)
}

/**
 * Runs [work] on this thread and on the others that are free, also on those that there is none for yet: they can [help].
 * It never waits for a thread that is busy elsewhere, which may itself be waiting for this one.
 */
@OptIn(ExperimentalAtomicApi::class)
private fun onThreads(work: () -> Unit) {
    val team = Team()
    team.work.store(work)
    startOnThreads(threadCount - 1) {
        team.others.incrementAndFetch()
        team.work.load()?.let(team::runs)
        if (team.others.decrementAndFetch() == 0) wakeUp()
    }
    team.runs(work)
    team.work.store(null)
    val patience = Patience()
    while (team.others.load() > 0) patience.rest()
}

private fun Team.runs(work: () -> Unit) {
    atWorkOn = this
    work()
    atWorkOn = null
}

/** Runs [work] on this thread and on those of its [team] that have run out of their own. */
@OptIn(ExperimentalAtomicApi::class)
private fun share(team: Team, work: () -> Unit) {
    val offered = team.offered
    val offer = Offer(work)
    val isOpen = offered.compareAndSet(null, offer)
    if (isOpen) wakeUp()
    work()
    if (!isOpen) return
    offered.compareAndSet(offer, null)
    val patience = Patience()
    while (offer.helpers.load() > 0) patience.rest()
}

/** Helps with what another thread of the team offers, or lets this one rest where none does. */
@OptIn(ExperimentalAtomicApi::class)
internal fun help(patience: Patience) {
    val offered = (atWorkOn as? Team)?.offered
    val offer = offered?.load() ?: return patience.rest()
    patience.renew()
    offer.helpers.incrementAndFetch()
    // Who offers it waits for its helpers only from when it is taken back.
    if (offered.load() === offer) {
        offer.work()
        offered.compareAndSet(offer, null)
    }
    if (offer.helpers.decrementAndFetch() == 0) wakeUp()
}

/**
 * Calls [action] once for each number below [count], in no order and on several threads. Each thread gets a [state] of its own.
 * What [action] does for one number must not depend on what it does for another.
 */
@OptIn(ExperimentalAtomicApi::class)
fun <S> forEachInParallel(count: Int, state: () -> S, action: (S, Int) -> Unit) {
    if (threadCount == 1 || count <= 1) {
        if (count > 0) state().let { own -> repeat(count) { action(own, it) } }
        return
    }
    val team = atWorkOn as? Team
    val next = AtomicInt(0)
    val unfinished = AtomicInt(count)
    val failure = AtomicReference<Throwable?>(null)
    val work = {
        runCatching {
            var i = next.fetchAndIncrement()
            if (i < count) {
                val own = state()
                while (i < count && failure.load() == null) {
                    action(own, i)
                    if (unfinished.decrementAndFetch() == 0) wakeUp()
                    i = next.fetchAndIncrement()
                }
            }
            val patience = Patience()
            if (team == null) while (unfinished.load() > 0 && failure.load() == null) help(patience)
        }.onFailure { failure.compareAndSet(null, it) }
        Unit
    }
    if (team != null) share(team, work) else onThreads(work)
    failure.load()?.let { throw it }
}

fun forEachInParallel(count: Int, action: (Int) -> Unit) = forEachInParallel(count, {}) { _, i -> action(i) }

/** What [change] gives for each number below [count], in their order. */
fun <S, T : Any> mapInParallel(count: Int, state: () -> S, change: (S, Int) -> T): List<T> {
    val results = MutableList<T?>(count) { null }
    forEachInParallel(count, state) { own, i -> results[i] = change(own, i) }
    return results.requireNoNulls()
}

/**
 * What [change] gives for each number below [count], in their order, on as many threads as there are [desks] at most. Each thread has one of
 * them for itself until then: they are for what takes much memory, which would else grow with the number of threads.
 */
@OptIn(ExperimentalAtomicApi::class)
fun <S, T : Any> mapInParallel(count: Int, desks: List<S>, change: (S, Int) -> T): List<T> {
    val results = MutableList<T?>(count) { null }
    val next = AtomicInt(0)
    forEachInParallel(minOf(count, desks.size)) { desk ->
        while (true) {
            val i = next.fetchAndIncrement()
            if (i >= count) break
            results[i] = change(desks[desk], i)
        }
    }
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
            val patience = Patience()
            while (unfinished.load() > 0 && failure.load() == null) {
                while (firstOpen < count && left.loadAt(firstOpen) == TAKEN) firstOpen++
                val i = (firstOpen until count).firstOrNull { left.loadAt(it) == 0 && left.compareAndSetAt(it, 0, TAKEN) }
                if (i == null) {
                    help(patience)
                } else {
                    patience.renew()
                    results[i] = change(own, i, done)
                    for (waiter in waiters[i]) left.decrementAndFetchAt(waiter)
                    unfinished.decrementAndFetch()
                    // Others may have waited for this one.
                    wakeUp()
                }
            }
        }.onFailure { failure.compareAndSet(null, it) }
        Unit
    }
    // Work that waits for other work can't be offered: whoever helped with it would wait as well.
    if (atWorkOn != null) {
        work()
    } else if (count > 0) {
        onThreads(work)
    }
    failure.load()?.let { throw it }
    return results.requireNoNulls()
}

private const val TAKEN = -1
private const val SHORTEST_REST = 50L

/** How many times a rest gets twice as long. */
private const val LONGER = 3
