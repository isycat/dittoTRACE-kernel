package dittotrace.work

import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.Worker

@OptIn(ObsoleteWorkersApi::class)
internal actual fun rest(microseconds: Long) {
    Worker.current.park(microseconds)
}

// Threads can sleep for as little as they rest.
internal actual fun wakeUp() = Unit
