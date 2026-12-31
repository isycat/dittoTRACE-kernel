package dittotrace.work

actual val threadCount: Int = 1

internal actual fun runOnThreads(count: Int, work: () -> Unit) = work()

internal actual fun rest(): Unit = error("Work waits for work that never comes")
