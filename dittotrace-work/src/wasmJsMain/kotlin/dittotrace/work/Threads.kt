package dittotrace.work

actual val threadCount: Int = 1

internal actual fun runOnThreads(count: Int, work: () -> Unit) = work()

internal actual var isAtWork = false

internal actual fun rest(microseconds: Long): Unit = error("Work waits for work that never comes")
