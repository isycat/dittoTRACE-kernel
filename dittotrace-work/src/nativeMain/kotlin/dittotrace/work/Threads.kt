package dittotrace.work

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker

@OptIn(ExperimentalNativeApi::class)
actual val threadCount: Int = Platform.getAvailableProcessors()

@OptIn(ObsoleteWorkersApi::class)
private val workers: List<Worker> by lazy { List(threadCount - 1) { Worker.start(name = "work $it") } }

@ThreadLocal
internal actual var isAtWork = false

@OptIn(ObsoleteWorkersApi::class)
internal actual fun runOnThreads(count: Int, work: () -> Unit) {
    val others = workers.take(count - 1).map { worker -> worker.execute(TransferMode.SAFE, { work }) { it() } }
    work()
    others.forEach { it.result }
}

@OptIn(ObsoleteWorkersApi::class)
internal actual fun rest(microseconds: Long) {
    Worker.current.park(microseconds)
}
