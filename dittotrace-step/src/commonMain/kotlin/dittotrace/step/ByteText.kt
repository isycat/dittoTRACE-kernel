package dittotrace.step

/** Text that grows, kept as bytes, because the files are large. */
internal class ByteText {
    private var buffer = ByteArray(FIRST_ROOM)
    var size = 0
        private set

    fun add(text: String): ByteText {
        room(text.length)
        for (c in text) buffer[size++] = c.code.toByte()
        return this
    }

    fun add(other: ByteText) = add(other.buffer, 0, other.size)

    /** Adds [data] [from] one place [to] another without line breaks and comments. References go to what [number] says. */
    fun copy(data: ByteArray, from: Int, to: Int, number: (Int) -> Int) {
        room(to - from)
        var at = from
        while (at < to) {
            val next = skipped(data, at)
            val b = data[at]
            when {
                b == HASH -> {
                    at = reference(data, at + 1, to, number)
                    continue
                }

                isComment(data, at) || b in 0..BLANK -> Unit

                else -> add(data, at, minOf(next, to))
            }
            at = next
        }
    }

    private fun reference(data: ByteArray, from: Int, to: Int, number: (Int) -> Int): Int {
        var id = 0
        var at = from
        while (at < to && data[at] in DIGITS) id = id * TEN + (data[at++] - ZERO)
        add("#").add(number(id).toString())
        return at
    }

    private fun add(data: ByteArray, from: Int, to: Int) {
        room(to - from)
        data.copyInto(buffer, size, from, to)
        size += to - from
    }

    private fun room(more: Int) {
        if (size + more > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + more))
    }

    /** Forgets all after the first [length] bytes. */
    fun cut(length: Int) {
        size = length
    }

    fun bytes(): ByteArray = buffer.copyOf(size)

    override fun toString(): String = CharArray(size) { (buffer[it].toInt() and BYTE).toChar() }.concatToString()

    private companion object {
        const val FIRST_ROOM = 256
        const val HASH = '#'.code.toByte()
        const val BYTE = 0xFF
    }
}
