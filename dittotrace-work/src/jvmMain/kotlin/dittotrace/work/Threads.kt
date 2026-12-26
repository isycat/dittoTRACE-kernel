package dittotrace.work

import java.util.concurrent.ForkJoinPool
import java.util.concurrent.locks.LockSupport

actual val threadCount: Int = Runtime.getRuntime().availableProcessors()

internal actual fun runOnThreads(count: Int, work: () -> Unit) {
    val others = List(count - 1) { ForkJoinPool.commonPool().submit(work) }
    work()
    others.forEach { it.join() }
}

private val atWork = ThreadLocal.withInitial { false }

internal actual var isAtWork: Boolean
    get() = atWork.get()
    set(value) = atWork.set(value)

internal actual fun rest(microseconds: Long) = LockSupport.parkNanos(microseconds * NANOS)

private const val NANOS = 1000L
