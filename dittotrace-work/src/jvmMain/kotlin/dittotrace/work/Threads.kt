package dittotrace.work

import java.util.concurrent.ForkJoinPool
import java.util.concurrent.locks.LockSupport

actual val threadCount: Int = Runtime.getRuntime().availableProcessors()

internal actual fun runOnThreads(count: Int, work: () -> Unit) {
    val others = List(count - 1) { ForkJoinPool.commonPool().submit(work) }
    work()
    others.forEach { it.join() }
}

internal actual fun rest() = LockSupport.parkNanos(REST)

private const val REST = 50_000L
