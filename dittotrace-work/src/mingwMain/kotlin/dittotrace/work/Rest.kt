package dittotrace.work

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.windows.AcquireSRWLockExclusive
import platform.windows.CONDITION_VARIABLE
import platform.windows.InitializeConditionVariable
import platform.windows.InitializeSRWLock
import platform.windows.ReleaseSRWLockExclusive
import platform.windows.SRWLOCK
import platform.windows.SleepConditionVariableSRW
import platform.windows.WakeAllConditionVariable

/**
 * Windows wakes sleeping threads only every 16 ms, which is as long as many of the pieces that work is cut into. So those that rest are woken
 * by those that have something for them. Where one goes to rest just as that happens, it sleeps until the next time.
 */
@OptIn(ExperimentalForeignApi::class)
private object Bell {
    private val lock = nativeHeap.alloc<SRWLOCK>().also { InitializeSRWLock(it.ptr) }
    private val rung = nativeHeap.alloc<CONDITION_VARIABLE>().also { InitializeConditionVariable(it.ptr) }

    fun await() {
        AcquireSRWLockExclusive(lock.ptr)
        SleepConditionVariableSRW(rung.ptr, lock.ptr, 1u, 0u)
        ReleaseSRWLockExclusive(lock.ptr)
    }

    fun ring() = WakeAllConditionVariable(rung.ptr)
}

internal actual fun rest(microseconds: Long) = Bell.await()

internal actual fun wakeUp() = Bell.ring()
