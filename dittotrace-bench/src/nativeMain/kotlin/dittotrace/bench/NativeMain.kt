package dittotrace.bench

import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

private const val HEAP = 512L shl 20

/** Kotlin/Native collects garbage whenever a few megabytes were used, so a program that opens large designs asks for more room. */
@OptIn(NativeRuntimeApi::class)
fun nativeMain(args: Array<String>) {
    GC.minHeapBytes = HEAP
    main(args)
}
