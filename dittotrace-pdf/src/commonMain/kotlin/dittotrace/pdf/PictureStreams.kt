package dittotrace.pdf

import dittotrace.drawing.pictureSize
import dittotrace.model.Bytes

private const val JPEG_MARK = 0xFF
private const val JPEG_FRAME_CHANNELS = 9
private const val CMYK = 4

/** The marks before a frame, among which three stand for something else. */
private val FRAMES = 0xC0..0xCF
private val NOT_FRAMES = setOf(0xC4, 0xC8, 0xCC)

private val ByteArray.isJpeg get() = size > 2 && this[0] == JPEG_MARK.toByte() && this[1] == 0xD8.toByte()

/** Whether the file is a picture that a page can show. */
internal fun ByteArray.isDrawable(): Boolean = if (isJpeg) jpegChannels() != null else PngFile.isPng(this) && PngFile.read(this) != null

/** Adds the picture in the file [content] and gives its number, or null where it cannot be shown. */
internal fun PdfObjects.add(content: Bytes): Int? =
    if (content.array.isJpeg) addJpeg(content.array) else PngFile.read(content.array)?.let(::add)

private fun image(width: Int, height: Int, space: String) =
    "/Type /XObject /Subtype /Image /Width $width /Height $height /ColorSpace /$space /BitsPerComponent 8"

/** A JPEG file is in the file as it is. */
private fun PdfObjects.addJpeg(file: ByteArray): Int? {
    val size = pictureSize(file) ?: return null
    val space = when (file.jpegChannels() ?: return null) {
        1 -> "DeviceGray"
        CMYK -> "DeviceCMYK /Decode [1 0 1 0 1 0 1 0]"
        else -> "DeviceRGB"
    }
    return addPacked(image(size.x, size.y, space) + " /Filter /DCTDecode", file)
}

private fun PdfObjects.add(picture: Pixels): Int {
    val opacity = picture.opacity?.let { addStream(image(picture.width, picture.height, "DeviceGray"), it) }
    val mask = if (opacity == null) "" else " /SMask $opacity 0 R"
    return addStream(image(picture.width, picture.height, "DeviceRGB") + mask, picture.colors)
}

/** How many colours are mixed for a point of a JPEG picture. */
private fun ByteArray.jpegChannels(): Int? {
    fun byte(at: Int) = this[at].toUByte().toInt()
    var at = 2
    while (at + JPEG_FRAME_CHANNELS < size && byte(at) == JPEG_MARK) {
        val kind = byte(at + 1)
        if (kind in FRAMES && kind !in NOT_FRAMES) return byte(at + JPEG_FRAME_CHANNELS)
        at += 2 + (byte(at + 2) shl Byte.SIZE_BITS or byte(at + 2 + 1))
    }
    return null
}
