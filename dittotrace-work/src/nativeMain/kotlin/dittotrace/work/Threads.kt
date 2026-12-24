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

/** Whether this thread is one of the [workers]. Those do work within their work alone, so that none waits for another. */
@ThreadLocal
private var isWorker = false

@OptIn(ObsoleteWorkersApi::class)
internal actual fun runOnThreads(count: Int, work: () -> Unit) {
    if (isWorker) return work()
    val others = workers.take(count - 1).map { worker ->
        worker.execute(TransferMode.SAFE, { work }) {
            isWorker = true
            it()
        }
    }
    work()
    others.forEach { it.result }
}

@OptIn(ObsoleteWorkersApi::class)
internal actual fun rest() {
    Worker.current.park(REST)
}

private const val REST = 50L
