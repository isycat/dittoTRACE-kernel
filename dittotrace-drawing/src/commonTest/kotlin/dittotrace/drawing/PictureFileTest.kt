package dittotrace.drawing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PictureFileTest {
    private fun bytes(hex: String) = hex.filterNot { it.isWhitespace() }.hexToByteArray()

    private val png = bytes(
        """89504E47 0D0A1A0A 0000000D 49484452 00000280 000001E0 08020000 00 00000000
        00000009 70485973 00002E23 00002E23 01 00000000""",
    )
    private val jpeg = bytes("FFD8 FFE0 0010 4A464946 00 0102 02 0076 0076 0000 FFC4 0004 0000 FFC2 0011 08 01E0 0280 03000000")
    private val bitmap = bytes("424D 00000000 00000000 36000000 28000000 80020000 20FEFFFF 0100 1800 00000000 00000000 232E0000 232E0000")

    @Test
    fun picturesSayHowLargeTheyAre() {
        for (file in listOf(png, jpeg, bitmap)) {
            assertEquals(Point(640, 480), pictureSize(file))
            assertEquals(300, PictureDensity.of(file).perInch)
        }
        val coarse = png.copyOf().also {
            it[43] = 0x0B
            it[44] = 0x13
        }
        assertEquals(72, PictureDensity.of(coarse).perInch)
        assertEquals(71, PictureDensity.of(coarse).perInchOfWholePixels)
        val usual = png.copyOf().also {
            it[43] = 0x0E
            it[44] = 0xC4.toByte()
        }
        assertEquals(96, PictureDensity.of(usual).perInch)
        assertEquals(94, PictureDensity.of(usual).perInchOfWholePixels)
    }

    @Test
    fun filesCutShortOrOfAnotherKindHaveNoSize() {
        for (file in listOf(ByteArray(0), png.copyOf(20), jpeg.copyOf(30), bitmap.copyOf(20), "GIF89a".encodeToByteArray())) {
            assertNull(pictureSize(file))
            PictureDensity.of(file)
        }
    }
}
