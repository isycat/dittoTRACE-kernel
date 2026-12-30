package dittotrace.work

import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

class ReleaseTest {
    /** While all threads are busy elsewhere, what others have finished must not pile up. */
    @Suppress("ExplicitGarbageCollectionCall") // It is about what a collection leaves.
    @Test
    fun whatIsDoneIsNotHeldByBusyThreads() {
        val end = CountDownLatch(1)
        val busy = CountDownLatch(threadCount)
        val other = thread {
            forEachInParallel(threadCount) {
                busy.countDown()
                end.await()
            }
        }
        busy.await()
        try {
            val held = List(20) { WeakReference(worked()) }
            System.gc()
            assertEquals(0, held.count { it.get() != null })
        } finally {
            end.countDown()
            other.join()
        }
    }

    /** Something large that threads were asked to work on together. */
    private fun worked(): ByteArray = ByteArray(1 shl 20).also { large -> forEachInParallel(2) { large[it] = 1 } }
}
