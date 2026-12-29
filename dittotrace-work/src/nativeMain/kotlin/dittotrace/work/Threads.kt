package dittotrace.work

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.concurrent.Worker

@OptIn(ExperimentalNativeApi::class)
actual val threadCount: Int = Platform.getAvailableProcessors()

@OptIn(ObsoleteWorkersApi::class)
private val workers: List<Worker> by lazy { List(threadCount - 1) { Worker.start(name = "work $it") } }

@ThreadLocal
internal actual var atWorkOn: Any? = null

@OptIn(ObsoleteWorkersApi::class)
internal actual fun startOnThreads(count: Int, work: () -> Unit) = workers.take(count).forEach { it.executeAfter(0, work) }

@OptIn(ObsoleteWorkersApi::class)
internal actual fun rest(microseconds: Long) {
    Worker.current.park(microseconds)
}
