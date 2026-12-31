package dittotrace.work

import java.util.concurrent.ForkJoinPool
import java.util.concurrent.locks.LockSupport

actual val threadCount: Int = Runtime.getRuntime().availableProcessors()

internal actual fun startOnThreads(count: Int, work: () -> Unit) = repeat(count) { ForkJoinPool.commonPool().execute(work) }

private val atWork = ThreadLocal<Any?>()

internal actual var atWorkOn: Any?
    get() = atWork.get()
    set(value) = atWork.set(value)

internal actual fun rest(microseconds: Long) = LockSupport.parkNanos(microseconds * NANOS)

// Threads can sleep for as little as they rest.
internal actual fun wakeUp() = Unit

private const val NANOS = 1000L
