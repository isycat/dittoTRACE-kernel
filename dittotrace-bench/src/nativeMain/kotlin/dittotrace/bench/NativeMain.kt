package dittotrace.bench

import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

private const val HEAP = 512L shl 20

/**
 * Kotlin/Native collects garbage whenever a few megabytes were used, and stops all threads where they fill memory faster than
 * that is done. A program that opens large designs asks for more room and lets its threads go on.
 */
@OptIn(NativeRuntimeApi::class)
fun nativeMain(args: Array<String>) {
    GC.minHeapBytes = HEAP
    GC.pauseOnTargetHeapOverflow = false
    main(args)
}
