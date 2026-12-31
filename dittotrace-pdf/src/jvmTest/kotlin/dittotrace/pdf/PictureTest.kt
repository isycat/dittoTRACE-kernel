package dittotrace.pdf

import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.model.Bytes
import java.awt.Color
import java.awt.image.BufferedImage
import java.awt.image.IndexColorModel
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pictures that Java wrote, read back. */
class PictureTest {
    private val random = Random(1)

    private fun png(picture: BufferedImage, isInterlaced: Boolean): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("png").next()
        val how = writer.defaultWriteParam
        if (isInterlaced) how.progressiveMode = ImageWriteParam.MODE_DEFAULT
        val bytes = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(bytes).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(picture, null, null), how)
        }
        return bytes.toByteArray()
    }

    private fun palette(bits: Int): IndexColorModel {
        val size = 1 shl bits
        return IndexColorModel(bits, size, random.nextBytes(size), random.nextBytes(size), random.nextBytes(size), random.nextBytes(size))
    }

    private fun BufferedImage.filled() = apply {
        for (i in 0 until width * height * raster.numBands) {
            val band = i % raster.numBands
            val x = i / raster.numBands % width
            val y = i / raster.numBands / width
            val most = (1 shl raster.sampleModel.getSampleSize(band)) - 1
            // Smooth in part, so that the writer has reason to use all of its filters.
            raster.setSample(x, y, band, if (y % 3 == 0) random.nextInt(most + 1) else (x * 5 + y * 3 + band * 40) and most)
        }
    }

    private val pictures = listOf(1, 2, 4, 8).map {
        BufferedImage(13, 11, if (it == 8) BufferedImage.TYPE_BYTE_INDEXED else BufferedImage.TYPE_BYTE_BINARY, palette(it))
    } + listOf(
        BufferedImage.TYPE_BYTE_GRAY,
        BufferedImage.TYPE_USHORT_GRAY,
        BufferedImage.TYPE_3BYTE_BGR,
        BufferedImage.TYPE_4BYTE_ABGR,
    ).map { BufferedImage(13, 11, it) }

    /** Red, green, blue and opacity as the file has them. Java itself shows gray pictures brighter. */
    private fun BufferedImage.valuesAt(x: Int, y: Int): List<Int> {
        if (raster.numBands == 1 && colorModel !is IndexColorModel) {
            val value = raster.getSample(x, y, 0) shr raster.sampleModel.getSampleSize(0) - 8
            return listOf(value, value, value, 255)
        }
        return Color(getRGB(x, y), true).run { listOf(red, green, blue, alpha) }
    }

    private fun Pixels.valuesAt(point: Int) =
        List(3) { colors[point * 3 + it].toUByte().toInt() } + (opacity?.get(point)?.toUByte()?.toInt() ?: 255)

    private fun assertSame(picture: BufferedImage, read: Pixels) {
        assertEquals(picture.width to picture.height, read.width to read.height)
        for (i in 0 until read.width * read.height) {
            val (x, y) = i % read.width to i / read.width
            assertEquals(picture.valuesAt(x, y), read.valuesAt(i), "type ${picture.type} at $x, $y")
        }
    }

    @Test
    fun picturesOfEveryKindAreReadAsJavaReadsThem() {
        for (picture in pictures) {
            picture.filled()
            assertSame(picture, assertNotNull(PngFile.read(png(picture, isInterlaced = false))))
            assertSame(picture, assertNotNull(PngFile.read(png(picture, isInterlaced = true))))
        }
    }

    @Test
    fun aBrokenFileIsNoPicture() {
        val file = png(pictures.last().filled(), isInterlaced = false)
        assertNull(PngFile.read(file.copyOf(file.size / 2)))
        for (i in 33 until file.size step 7) PngFile.read(file.copyOf().also { it[i] = 77 })
    }

    @Test
    fun aJpegFileIsKeptAsItIs() {
        val bytes = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(16, 8, BufferedImage.TYPE_INT_RGB), "jpg", bytes)
        val page = PdfPage(RealPoint(100.0, 100.0), PdfPlacement(1000.0))
        repeat(2) { assertTrue(page.draw(Bytes(bytes.toByteArray()), Point(50_000, 50_000), Point(1600, 800))) }
        val file = pdfFile(PdfFacts("", "2026-01-01T00:00:00Z", "test"), listOf(page)).toString(Charsets.ISO_8859_1)
        assertContains(file, "/Width 16 /Height 8 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${bytes.size()} ")
        assertEquals(1, Regex("/Subtype /Image").findAll(file).count())
        assertContains(file, bytes.toString(Charsets.ISO_8859_1))
    }
}
