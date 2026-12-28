package dittotrace.packing

/** Bytes put one after the other, or copied from those put before. */
internal class Output(size: Int) {
    private var buffer = ByteArray(size)
    var size = 0
        private set

    fun put(b: Byte) {
        if (size == buffer.size) buffer = buffer.copyOf(buffer.size * 2)
        buffer[size++] = b
    }

    fun put(bytes: ByteArray, from: Int, length: Int) {
        ensure(from >= 0 && length >= 0 && from + length <= bytes.size) { "compressed data runs past its end" }
        grow(length)
        bytes.copyInto(buffer, size, from, from + length)
        size += length
    }

    /** The four bytes of [value], the lowest first. */
    fun putInt(value: Int) {
        grow(Int.SIZE_BYTES)
        for (i in 0 until Int.SIZE_BYTES) buffer[size + i] = (value ushr (i * Byte.SIZE_BITS)).toByte()
        size += Int.SIZE_BYTES
    }

    /** [length] bytes copied from [distance] back, overlapping as the copy runs. */
    fun copy(distance: Int, length: Int) {
        ensure(distance in 1..size) { "a copy from before the start of the data" }
        grow(length)
        var from = size - distance
        repeat(length) { buffer[size++] = buffer[from++] }
    }

    private fun grow(more: Int) {
        if (size + more > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + more))
    }

    /** What was put here. Nothing may be put after it. */
    fun bytes(): ByteArray = if (size == buffer.size) buffer else buffer.copyOf(size)
}
