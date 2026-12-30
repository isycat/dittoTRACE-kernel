package dittotrace.work

actual val threadCount: Int = 1

internal actual fun startOnThreads(count: Int, work: () -> Unit) = Unit

internal actual var atWorkOn: Any? = null

internal actual fun rest(microseconds: Long): Unit = error("Work waits for work that never comes")

// There is only one thread.
internal actual fun wakeUp() = Unit
