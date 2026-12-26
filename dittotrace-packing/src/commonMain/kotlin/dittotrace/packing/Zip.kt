package dittotrace.packing

/** A file in a ZIP file. The steps of its [name] have `/` between them. */
class ZipEntry(val name: String, val bytes: ByteArray)

/** ZIP files. The same entries always come to the same bytes: all have the first date that the format knows. */
object Zip {
    private const val LOCAL = 0x04034b50
    private const val CENTRAL = 0x02014b50
    private const val END = 0x06054b50
    private const val VERSION = 20
    private const val HAS_UTF8_NAMES = 0x0800
    private const val IS_ENCRYPTED = 1
    private const val STORED = 0
    private const val DEFLATED = 8
    private const val FIRST_DAY = 0x21
    private const val LOCAL_SIZE = 30
    private const val CENTRAL_SIZE = 46
    private const val END_SIZE = 22

    /** The room for a comment, a disk and attributes, which are all zero. */
    private const val NO_COMMENT_SIZE = 10

    /** Where the values are in the end of the directory, and in one of its entries. In the head of a file they are two bytes earlier. */
    private const val END_COUNT = 10
    private const val END_START = 16
    private const val FLAGS = 8
    private const val METHOD = 10
    private const val SUM = 16
    private const val PACKED_SIZE = 20
    private const val SIZE = 24
    private const val NAME_SIZE = 28
    private const val EXTRA_SIZE = 30
    private const val COMMENT_SIZE = 32
    private const val START = 42
    private const val LOCAL_SHIFT = 2
    private const val MOST = 0xFFFF
    private const val SMALL = 1 shl 16
    private const val USUAL_LIMIT = 1L shl 30

    /** Whether [data] starts as a ZIP file with something in it does. */
    fun isZip(data: ByteArray): Boolean = data.size >= END_SIZE && Zstd.le(data, 0, Int.SIZE_BYTES).toInt() == LOCAL

    fun write(entries: List<ZipEntry>): ByteArray {
        require(entries.size < MOST) { "too many files for a ZIP file" }
        val out = Output(SMALL)
        val central = Output(entries.size * CENTRAL_SIZE * 2 + END_SIZE)
        for (entry in entries) {
            val name = entry.name.encodeToByteArray()
            require(name.size <= MOST) { "the name of a file is too long for a ZIP file" }
            val packed = Deflate.pack(entry.bytes)
            val isSmaller = packed.size < entry.bytes.size
            val stored = if (isSmaller) packed else entry.bytes
            val head = Output(CENTRAL_SIZE)
            head.putLittle(VERSION, Short.SIZE_BYTES)
            head.putLittle(HAS_UTF8_NAMES, Short.SIZE_BYTES)
            head.putLittle(if (isSmaller) DEFLATED else STORED, Short.SIZE_BYTES)
            head.putLittle(0, Short.SIZE_BYTES)
            head.putLittle(FIRST_DAY, Short.SIZE_BYTES)
            head.putLittle(crc32(entry.bytes), Int.SIZE_BYTES)
            head.putLittle(stored.size, Int.SIZE_BYTES)
            head.putLittle(entry.bytes.size, Int.SIZE_BYTES)
            head.putLittle(name.size, Short.SIZE_BYTES)

            // No extra data; and in the directory no comment, the first disk, and no attributes.
            head.putLittle(0, Short.SIZE_BYTES)
            val start = out.size
            out.putLittle(LOCAL, Int.SIZE_BYTES)
            out.putAll(head.bytes())
            out.putAll(name)
            out.putAll(stored)
            central.putLittle(CENTRAL, Int.SIZE_BYTES)
            central.putLittle(VERSION, Short.SIZE_BYTES)
            central.putAll(head.bytes())
            central.putAll(ByteArray(NO_COMMENT_SIZE))
            central.putLittle(start, Int.SIZE_BYTES)
            central.putAll(name)
        }
        val start = out.size
        out.putAll(central.bytes())
        out.putLittle(END, Int.SIZE_BYTES)
        out.putLittle(0, Int.SIZE_BYTES)
        repeat(2) { out.putLittle(entries.size, Short.SIZE_BYTES) }
        out.putLittle(central.size, Int.SIZE_BYTES)
        out.putLittle(start, Int.SIZE_BYTES)
        out.putLittle(0, Short.SIZE_BYTES)
        return out.bytes()
    }

    private fun Output.putAll(bytes: ByteArray) = put(bytes, 0, bytes.size)

    /** The files in the ZIP file [data], without folders. Files that unpack to more than [limit] bytes in all are a [PackingError]. */
    fun read(data: ByteArray, limit: Long = USUAL_LIMIT): List<ZipEntry> {
        fun short(at: Int) = Zstd.le(data, at, Short.SIZE_BYTES).toInt()

        fun int(at: Int) = Zstd.le(data, at, Int.SIZE_BYTES).toInt()
        val end = (data.size - END_SIZE downTo maxOf(0, data.size - END_SIZE - MOST)).find { int(it) == END } ?: fail("not a ZIP file")
        var at = int(end + END_START)
        var total = 0L
        val entries = ArrayList<ZipEntry>()
        repeat(short(end + END_COUNT)) {
            ensure(int(at) == CENTRAL) { "the directory of the ZIP file is broken" }
            val nameSize = short(at + NAME_SIZE)
            val next = at + CENTRAL_SIZE + nameSize + short(at + EXTRA_SIZE) + short(at + COMMENT_SIZE)
            ensure(next <= data.size) { "the directory of the ZIP file is broken" }
            val name = data.decodeToString(at + CENTRAL_SIZE, at + CENTRAL_SIZE + nameSize)
            val packedSize = int(at + PACKED_SIZE)
            val size = int(at + SIZE)
            val local = int(at + START)
            ensure(packedSize >= 0 && size >= 0 && local >= 0) { "$name is too large" }
            total += size
            ensure(total <= limit) { "the files in the ZIP file are too large" }
            ensure(short(at + FLAGS) and IS_ENCRYPTED == 0) { "$name is encrypted" }
            if (!name.endsWith('/')) {
                ensure(int(local) == LOCAL) { "$name is not where the directory of the ZIP file says" }
                val start = local + LOCAL_SIZE + short(local + NAME_SIZE - LOCAL_SHIFT) + short(local + EXTRA_SIZE - LOCAL_SHIFT)
                ensure(start + packedSize.toLong() <= data.size) { "$name is cut off" }
                val packed = data.copyOfRange(start, start + packedSize)
                val bytes = when (short(at + METHOD)) {
                    STORED -> packed
                    DEFLATED -> Deflate.unpack(packed, size)
                    else -> fail("$name is packed in an unknown way")
                }
                ensure(bytes.size == size && crc32(bytes) == int(at + SUM)) { "$name is damaged" }
                entries += ZipEntry(name, bytes)
            }
            at = next
        }
        return entries
    }
}
