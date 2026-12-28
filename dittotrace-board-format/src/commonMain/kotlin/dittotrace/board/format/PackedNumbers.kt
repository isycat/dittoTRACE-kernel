package dittotrace.board.format

import dittotrace.syntax.ByteSink

private const val PART_BITS = 7
private const val PART = 0x7F
private const val MORE = 0x80
private const val SIGN_SHIFT = 63

/** Writes numbers in as few bytes as each needs, small ones in one. */
internal class NumberPacker {
    private val sink = ByteSink()

    /** Writes [value], which has to be small and above zero to be short. */
    fun number(value: Long) {
        var left = value
        while (left and PART.toLong().inv() != 0L) {
            sink.byte(left.toInt() and PART or MORE)
            left = left ushr PART_BITS
        }
        sink.byte(left.toInt())
    }

    fun number(value: Int) = number(value.toLong())

    /** Writes [value], which is short where it is near zero on either side. */
    fun signed(value: Long) = number(value shl 1 xor (value shr SIGN_SHIFT))

    fun bytes(bytes: ByteArray) {
        number(bytes.size)
        sink.bytes(bytes)
    }

    fun text(text: String) = bytes(text.encodeToByteArray())

    fun toByteArray(): ByteArray = sink.toByteArray()
}

/** What is not as a [NumberPacker] wrote it. */
internal class PackedNumbersError : Exception("packed numbers end too early or are too large")

/** Reads what a [NumberPacker] wrote. */
internal class NumberUnpacker(private val bytes: ByteArray) {
    private var at = 0

    fun number(): Long {
        var value = 0L
        var shift = 0
        while (at < bytes.size && shift <= SIGN_SHIFT) {
            val part = bytes[at++].toInt()
            value = value or ((part and PART).toLong() shl shift)
            if (part and MORE == 0) return value
            shift += PART_BITS
        }
        throw PackedNumbersError()
    }

    /** A number of things that each take a byte or more, so that a broken file can't ask for more room than there is. */
    fun count(): Int = number().let { if (it in 0..bytes.size - at) it.toInt() else throw PackedNumbersError() }

    fun int(): Int = number().toInt()

    fun signed(): Long = number().let { it ushr 1 xor -(it and 1) }

    fun bytes(): ByteArray {
        val size = count()
        at += size
        return bytes.copyOfRange(at - size, at)
    }

    fun text(): String = bytes().decodeToString()
}
