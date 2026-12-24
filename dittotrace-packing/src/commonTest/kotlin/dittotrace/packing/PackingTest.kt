package dittotrace.packing

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PackingTest {
    private fun packedSize(data: ByteArray, name: String): Int {
        val packed = Zstd.pack(data)
        assertContentEquals(data, Zstd.unpack(packed), name)
        return packed.size
    }

    @Test
    fun whatIsPackedComesBack() {
        val random = Random(1)
        assertEquals(10, packedSize(ByteArray(0), "nothing") - 2)
        packedSize("Hello, World!".encodeToByteArray(), "short")
        assertTrue(packedSize("Hello, World!".repeat(100_000).encodeToByteArray(), "repeated") < 500)
        assertTrue(packedSize(ByteArray(100_000) { it.toByte() }, "sequence") < 1_000)
        assertTrue(packedSize(random.nextBytes(100_000), "random") < 100_100)
        assertTrue(packedSize(ByteArray(300_000), "zeros") < 100)
        for (size in 1..300) packedSize(ByteArray(size) { ('a' + random.nextInt(1 + size % 9)).code.toByte() }, "letters $size")
        for (kinds in 2..256 step 7) {
            packedSize(ByteArray(3_000) { minOf(random.nextInt(kinds), random.nextInt(kinds)).toByte() }, "kinds $kinds")
        }
    }

    @Test
    fun textIsPackedWell() {
        val text = buildString {
            val random = Random(2)
            repeat(5_000) { append("#$it=CARTESIAN_POINT('',(${random.nextInt(9999) / 100.0},${random.nextInt(9999) / 100.0},0.));\n") }
        }.encodeToByteArray()
        assertTrue(packedSize(text, "text") * 4 < text.size)
    }

    @Test
    fun brokenDataIsRefused() {
        assertFailsWith<PackingError> { Zstd.unpack("not packed".encodeToByteArray()) }
        val packed = Zstd.pack("Hello, World!".repeat(100).encodeToByteArray())
        assertFailsWith<PackingError> { Zstd.unpack(packed.copyOf(packed.size - 3)) }
    }

    @Test
    fun hashesAreTheUsualOnes() {
        assertEquals("E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855".lowercase(), sha256(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc".encodeToByteArray()))
        val fox = "The quick brown fox jumps over the lazy dog".encodeToByteArray()
        assertEquals("E34BBC7BBC071B6C7A433CA9C49A9347", murmurHash(fox, 0))
        assertEquals("00000000000000000000000000000000", murmurHash(ByteArray(0), 0))
    }
}
