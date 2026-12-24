package dittotrace.files

import dittotrace.model.Bytes
import dittotrace.model.EmbeddedFile
import dittotrace.model.EmbeddedFiles
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EmbeddedFilePackingTest {
    @Test
    fun decompressAndDecode_OK() {
        val content = "Hello, World!".encodeToByteArray()
        val file = embeddedFile("part.STEP", content)
        assertEquals(EmbeddedFile.Kind.MODEL, file.kind)
        assertContentEquals(content, file.unpacked())
        assertNull(file.copy(checksum = "x" + file.checksum.drop(1)).unpacked())
        assertNull(file.copy(compressed = Bytes(content)).unpacked())
    }

    /** The checksums that KiCad's own code gives, the present one and the one it had at first. */
    @Test
    fun decompressAndDecode_V1HashFallback() {
        val known = listOf(
            Triple("Hello, World!", "2BE1A52292375C6D44AA68AAFC9DE02B", "0FC02384A29118F69FFB8F37551022E3"),
            Triple("12345678901234567", "FDA2D84B6629CD06F46C2E73C325CEAB", "337DA4DB960EF44A3BB25799E3920F3E"),
            Triple("1234567890123456789012345678901", "4E92E56840844882681D1E5C7AEFCAF7", "94D5A7EEF7F8F9C05E5E76319B34F732"),
            Triple("abcd", "AEC4FDD5CF9A97318C6ABD52D3F18B94", "00A398E56A9B70BA34CD32AC4544B9B7"),
        )
        for ((text, now, first) in known) {
            val file = embeddedFile("note.txt", text.encodeToByteArray())
            assertEquals(now, file.checksum)
            assertNotNull(file.copy(checksum = first).unpacked(), text)
        }
    }

    @Test
    fun addFile_OverwriteWithSameName() {
        val first = embeddedFile("a.ttf", byteArrayOf(1))
        val second = embeddedFile("a.ttf", byteArrayOf(2))
        assertEquals(mapOf("a.ttf" to second), EmbeddedFiles().with(first).with(second).files)
        assertEquals(listOf("a.ttf"), EmbeddedFiles().with(first).with(first.copy(name = "b.ttf")).files.keys.toList())
    }
}
