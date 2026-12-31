package dittotrace.packing

/** Files that are packed by themselves, as those that end in `.gz`. */
object Gzip {
    private const val FIRST = 0x1F
    private const val SECOND = 0x8B
    private const val HEAD = 10
    private const val TAIL = 8
    private const val FLAGS = 3
    private const val HAS_CHECK = 2
    private const val HAS_EXTRA = 4
    private const val HAS_NAME = 8
    private const val HAS_REMARK = 16
    private const val USUAL_LIMIT = 1 shl 30

    fun isGzip(data: ByteArray): Boolean = data.size >= HEAD + TAIL && Zstd.le(data, 0, 2).toInt() == FIRST + (SECOND shl Byte.SIZE_BITS)

    /** The file in [data]. One that is damaged, or larger than [limit], is a [PackingError]. */
    fun unpack(data: ByteArray, limit: Int = USUAL_LIMIT): ByteArray {
        ensure(isGzip(data)) { "not a gzip file" }
        val flags = data[FLAGS].toInt()
        var at = HEAD
        fun skipText() {
            while (at < data.size && data[at] != 0.toByte()) at++
            at++
        }
        if (flags and HAS_EXTRA != 0) at += 2 + Zstd.le(data, at, 2).toInt()
        if (flags and HAS_NAME != 0) skipText()
        if (flags and HAS_REMARK != 0) skipText()
        if (flags and HAS_CHECK != 0) at += 2
        val end = data.size - TAIL
        ensure(at < end) { "the gzip file is cut off" }
        val size = Zstd.le(data, end + Int.SIZE_BYTES, Int.SIZE_BYTES).toInt()
        ensure(size in 0..limit) { "the gzip file is too large" }
        val bytes = Deflate.unpack(data.copyOfRange(at, end), size)
        ensure(crc32(bytes) == Zstd.le(data, end, Int.SIZE_BYTES).toInt()) { "the gzip file is damaged" }
        return bytes
    }
}
