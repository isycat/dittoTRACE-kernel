package dittotrace.packing

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ZipTest {
    private fun packedSize(data: ByteArray, name: String): Int {
        val packed = Deflate.pack(data)
        assertContentEquals(data, Deflate.unpack(packed, data.size), name)
        assertContentEquals(data, Deflate.unpack(Deflater(data, isQuick = true).pack(), data.size), "$name, packed quickly")
        return packed.size
    }

    @Test
    fun whatIsDeflatedComesBack() {
        val random = Random(1)
        packedSize(ByteArray(0), "nothing")
        assertTrue(packedSize("Hello, World!".repeat(100_000).encodeToByteArray(), "repeated") < 8_000)
        assertTrue(packedSize(random.nextBytes(200_000), "random") < 200_100)
        assertTrue(packedSize(ByteArray(300_000), "zeros") < 400)
        for (size in 1..300) packedSize(ByteArray(size) { ('a' + random.nextInt(1 + size % 9)).code.toByte() }, "letters $size")
        for (kinds in 2..256 step 7) {
            packedSize(ByteArray(3_000) { minOf(random.nextInt(kinds), random.nextInt(kinds)).toByte() }, "kinds $kinds")
        }
        // Codes for bytes that are each twice as rare as the last would be too long.
        val steep = ArrayList<Byte>()
        for (kind in 0..17) repeat(1 shl (17 - kind)) { steep += kind.toByte() }
        packedSize(steep.shuffled(random).toByteArray(), "steep")
        packedSize(random.nextBytes(40_000).let { it + it }, "far")
    }

    @Test
    fun textDeflatesWell() {
        val random = Random(2)
        val text = buildString { repeat(20_000) { append("(segment (start ${random.nextInt(9999) / 100.0} 5) (width 0.2))\n") } }
        assertTrue(packedSize(text.encodeToByteArray(), "text") * 6 < text.length)
    }

    @Test
    fun checkSumsAreTheUsualOnes() {
        val digits = "123456789".encodeToByteArray()
        assertEquals(0xCBF43926.toInt(), crc32(digits))
        assertEquals(0x091E01DE, adler32(digits))
        val packed = Deflate.packWithSum(digits)
        assertContentEquals(digits, Deflate.unpack(packed.copyOfRange(2, packed.size - 4), digits.size))
        assertEquals(0xDE.toByte(), packed.last())
    }

    @Test
    fun checkSumsAreRightAtEveryLength() {
        val data = Random(4).nextBytes(70)
        for (size in 0..data.size) {
            var sum = -1
            for (byte in data.copyOf(size)) {
                sum = sum xor byte.toUByte().toInt()
                repeat(8) { sum = if (sum and 1 != 0) (sum ushr 1) xor 0xEDB88320.toInt() else sum ushr 1 }
            }
            assertEquals(sum.inv(), crc32(data.copyOf(size)), "$size bytes")
        }
    }

    @Test
    fun aFileIsPackedAsItWasAskedFor() {
        val text = "(segment (start 1 5) (width 0.2))".repeat(200).encodeToByteArray()
        fun zipped(packing: ZipEntry.Packing) = Zip.write(listOf(ZipEntry("text", text, packing)))
        val sizes = ZipEntry.Packing.entries.associateWith { packing ->
            zipped(packing).also { assertContentEquals(text, Zip.read(it).single().bytes) }.size
        }
        assertTrue(sizes.getValue(ZipEntry.Packing.QUICK) < text.size / 10)
        assertTrue(sizes.getValue(ZipEntry.Packing.NONE) > text.size)
    }

    private val files = listOf(
        ZipEntry("a.txt", "a".repeat(1000).encodeToByteArray()),
        ZipEntry("folder/Gehäuse.step", Random(3).nextBytes(500)),
        ZipEntry("empty", ByteArray(0)),
    )

    @Test
    fun aZipFileGivesItsFilesBack() {
        val zip = Zip.write(files)
        assertTrue(Zip.isZip(zip))
        assertContentEquals(zip, Zip.write(files))
        val read = Zip.read(zip)
        assertEquals(files.map { it.name }, read.map { it.name })
        for ((file, back) in files.zip(read)) assertContentEquals(file.bytes, back.bytes)
        assertEquals(emptyList(), Zip.read(Zip.write(emptyList())))
    }

    @Test
    fun brokenZipFilesAreRefused() {
        val zip = Zip.write(files)
        assertFailsWith<PackingError> { Zip.read(zip.copyOf(zip.size / 2)) }
        assertFailsWith<PackingError> { Zip.read("not a zip file, but long enough".encodeToByteArray()) }
        assertFailsWith<PackingError> { Zip.read(zip, limit = 1000) }
        assertFailsWith<PackingError> { Deflate.unpack(Deflate.pack(ByteArray(1000)), 999) }
        assertFailsWith<PackingError> { Deflate.unpack(Deflate.pack(ByteArray(1000)), 1001) }
        val random = Random(4)
        repeat(2_000) {
            val broken = zip.copyOf()
            broken[random.nextInt(broken.size)] = random.nextInt().toByte()
            try {
                Zip.read(broken)
            } catch (_: PackingError) {
                // This is the only error there may be.
            }
        }
    }

    /** What gzip makes of [text], with the name and the remark that it can hold. */
    private fun gzip(text: String): ByteArray {
        val data = text.encodeToByteArray()
        fun little(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }
        val head = byteArrayOf(0x1F, 0x8B.toByte(), 8, 0x18, 0, 0, 0, 0, 0, 3) + "a.txt\u0000hello\u0000".encodeToByteArray()
        return head + Deflate.pack(data) + little(crc32(data)) + little(data.size)
    }

    @Test
    fun aFilePackedByItselfIsRead() {
        val file = gzip("Hello, World!")
        assertTrue(Gzip.isGzip(file))
        assertEquals("Hello, World!", Gzip.unpack(file).decodeToString())
        assertFailsWith<PackingError> { Gzip.unpack(file, limit = 5) }
        assertFailsWith<PackingError> { Gzip.unpack(file.copyOf(file.size - 1)) }
        assertFailsWith<PackingError> { Gzip.unpack(file.also { it[it.size - 8]++ }) }
        assertFailsWith<PackingError> { Gzip.unpack(byteArrayOf(1, 2, 3)) }
    }
}
