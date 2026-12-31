package dittotrace.packing

/** A file in a ZIP file. The steps of its [name] have `/` between them. */
class ZipEntry private constructor(val name: String, plain: ByteArray?, given: Packed?, private val packing: Packing) {
    constructor(name: String, bytes: ByteArray, packing: Packing = Packing.SMALL) : this(name, bytes, null, packing)

    internal constructor(name: String, packed: Packed) : this(name, null, packed, Packing.SMALL)

    /** What is in the file. One that was opened and not read is unpacked now, which is a [PackingError] where it is damaged. */
    val bytes: ByteArray by lazy(LazyThreadSafetyMode.PUBLICATION) { plain ?: checkNotNull(given).unpacked(name) }

    /** The file as it is in ZIP files. It is packed once. */
    internal val packed: Packed by lazy(LazyThreadSafetyMode.PUBLICATION) { given ?: Packed.of(bytes, packing) }

    /** Whether a file is to be small in a ZIP file, or to be there soon, or is not packed at all. */
    enum class Packing { SMALL, QUICK, NONE }
}

/** A file as it is in a ZIP file: the [length] bytes of [data] from [start] on, which unpack to [size] bytes with the check sum [sum]. */
internal class Packed(val data: ByteArray, val start: Int, val length: Int, val isDeflated: Boolean, val size: Int, val sum: Int) {
    fun unpacked(name: String): ByteArray {
        val packed = data.copyOfRange(start, start + length)
        val bytes = if (isDeflated) Deflate.unpack(packed, size) else packed
        ensure(bytes.size == size && crc32(bytes) == sum) { "$name is damaged" }
        return bytes
    }

    companion object {
        fun of(bytes: ByteArray, packing: ZipEntry.Packing): Packed {
            val packed = if (packing == ZipEntry.Packing.NONE) bytes else Deflater(bytes, packing == ZipEntry.Packing.QUICK).pack()
            val isSmaller = packed.size < bytes.size
            val data = if (isSmaller) packed else bytes
            return Packed(data, 0, data.size, isSmaller, bytes.size, crc32(bytes))
        }
    }
}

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
    private const val USUAL_LIMIT = 1L shl 30

    /** Whether [data] starts as a ZIP file with something in it does. */
    fun isZip(data: ByteArray): Boolean = data.size >= END_SIZE && Zstd.le(data, 0, Int.SIZE_BYTES).toInt() == LOCAL

    fun write(entries: List<ZipEntry>): ByteArray {
        require(entries.size < MOST) { "too many files for a ZIP file" }
        val names = entries.map { it.name.encodeToByteArray() }
        val centralSize = names.sumOf { CENTRAL_SIZE + it.size }
        val out = Output(entries.indices.sumOf { LOCAL_SIZE + names[it].size + entries[it].packed.length } + centralSize + END_SIZE)
        val central = Output(centralSize)
        for ((entry, name) in entries.zip(names)) {
            require(name.size <= MOST) { "the name of a file is too long for a ZIP file" }
            val packed = entry.packed
            val head = Output(CENTRAL_SIZE)
            head.putLittle(VERSION, Short.SIZE_BYTES)
            head.putLittle(HAS_UTF8_NAMES, Short.SIZE_BYTES)
            head.putLittle(if (packed.isDeflated) DEFLATED else STORED, Short.SIZE_BYTES)
            head.putLittle(0, Short.SIZE_BYTES)
            head.putLittle(FIRST_DAY, Short.SIZE_BYTES)
            head.putLittle(packed.sum, Int.SIZE_BYTES)
            head.putLittle(packed.length, Int.SIZE_BYTES)
            head.putLittle(packed.size, Int.SIZE_BYTES)
            head.putLittle(name.size, Short.SIZE_BYTES)

            // No extra data; and in the directory no comment, the first disk, and no attributes.
            head.putLittle(0, Short.SIZE_BYTES)
            val start = out.size
            out.putLittle(LOCAL, Int.SIZE_BYTES)
            out.putAll(head.bytes())
            out.putAll(name)
            out.put(packed.data, packed.start, packed.length)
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
    fun read(data: ByteArray, limit: Long = USUAL_LIMIT): List<ZipEntry> = open(data, limit).onEach { it.bytes }

    /** The same as [read], but the files are only unpacked, and seen to be whole, when what is in them is asked for. */
    fun open(data: ByteArray, limit: Long = USUAL_LIMIT): List<ZipEntry> {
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
                val method = short(at + METHOD)
                ensure(method == STORED || method == DEFLATED) { "$name is packed in an unknown way" }
                entries += ZipEntry(name, Packed(data, start, packedSize, method == DEFLATED, size, int(at + SUM)))
            }
            at = next
        }
        return entries
    }
}
