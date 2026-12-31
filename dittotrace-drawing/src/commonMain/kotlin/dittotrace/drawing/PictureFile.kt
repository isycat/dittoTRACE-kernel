package dittotrace.drawing

import dittotrace.geometry.Point
import dittotrace.maths.rounded
import kotlin.math.abs

/** The pixels in a unit of length that a picture file asks for. */
class PictureDensity internal constructor(private val pixels: Double, private val unitsPerInch: Double) {
    val perInch: Int get() = if (pixels > 1.0) (pixels * unitsPerInch).rounded() else PLAIN

    /** What versions of KiCad that dropped the fraction of [pixels] took it for. */
    val perInchOfWholePixels: Int get() = pixels.toInt().let { if (it > 1) (it * unitsPerInch).rounded() else perInch }

    /** By how much the scale of a picture is more than those versions wrote it. */
    val factor: Double get() = perInch.toDouble() / perInchOfWholePixels

    companion object {
        const val PLAIN = 300
        private const val CENTIMETRES = 2.54
        private const val CENTIMETRES_PER_METRE = 100.0
        private const val PNG_CHUNKS = 8
        private const val PNG_DENSITY_CHUNK = 9
        private const val PNG_CHUNK_FRAME = 12
        private const val JPEG_APP0 = 0xE0
        private const val JPEG_SCAN = 0xDA
        private const val JPEG_SEGMENT = 4
        private const val JFIF_SIZE = 14
        private const val JFIF_PIXELS = 12
        private const val BMP_DENSITY = 38

        fun of(file: ByteArray): PictureDensity = when {
            file.isPng -> ofPng(file)
            file.isJpeg -> ofJpeg(file)
            file.isBmp && file.size >= BMP_DENSITY + Int.SIZE_BYTES ->
                PictureDensity(file.int(BMP_DENSITY).reversedBytes() / CENTIMETRES_PER_METRE, CENTIMETRES)
            else -> null
        } ?: PictureDensity(0.0, 1.0)

        /** Looks for the chunk `pHYs`, which gives pixels in a metre where its last byte is 1. */
        private fun ofPng(file: ByteArray): PictureDensity? {
            var at = PNG_CHUNKS
            while (at + PNG_CHUNK_FRAME <= file.size) {
                val size = file.int(at)
                if (size < 0 || size > file.size - at - PNG_CHUNK_FRAME) return null
                if (size == PNG_DENSITY_CHUNK && file.hasTag(at + Int.SIZE_BYTES, "pHYs")) {
                    val content = at + 2 * Int.SIZE_BYTES
                    val pixels = file.int(content).toDouble()
                    val isMetric = file[content + size - 1].toInt() == 1
                    return if (isMetric) PictureDensity(pixels / CENTIMETRES_PER_METRE, CENTIMETRES) else PictureDensity(pixels, 1.0)
                }
                at += size + PNG_CHUNK_FRAME
            }
            return null
        }

        /** Looks for the segment `JFIF` before the picture itself. */
        private fun ofJpeg(file: ByteArray): PictureDensity? {
            var at = 2
            while (at + JPEG_SEGMENT <= file.size && file.byte(at) == JPEG_MARK && file.byte(at + 1) != JPEG_SCAN) {
                val size = file.short(at + 2)
                val isWhole = size >= JFIF_SIZE && at + 2 + JFIF_SIZE <= file.size
                if (isWhole && file.byte(at + 1) == JPEG_APP0 && file.hasTag(at + JPEG_SEGMENT, "JFIF")) {
                    val pixels = file.short(at + JFIF_PIXELS).toDouble()
                    return PictureDensity(pixels, if (file.byte(at + JFIF_PIXELS - 1) == 2) CENTIMETRES else 1.0)
                }
                at += 2 + size
            }
            return null
        }
    }
}

/** How many pixels wide and high the PNG, JPEG or BMP [file] is, null where it is none of these. */
fun pictureSize(file: ByteArray): Point? = when {
    file.isPng && file.size >= PNG_SIZE + 2 * Int.SIZE_BYTES -> Point(file.int(PNG_SIZE), file.int(PNG_SIZE + Int.SIZE_BYTES))
    file.isJpeg -> jpegSize(file)
    file.isBmp && file.size >= BMP_SIZE + 2 * Int.SIZE_BYTES ->
        Point(file.int(BMP_SIZE).reversedBytes(), abs(file.int(BMP_SIZE + Int.SIZE_BYTES).reversedBytes()))
    else -> null
}

/** Looks for the segment that begins a frame. */
private fun jpegSize(file: ByteArray): Point? {
    var at = 2
    while (at + JPEG_FRAME <= file.size && file.byte(at) == JPEG_MARK) {
        val kind = file.byte(at + 1)
        if (kind in JPEG_FRAMES) {
            val height = at + 5
            return Point(file.short(height + 2), file.short(height))
        }
        at += 2 + file.short(at + 2)
    }
    return null
}

private const val PNG_SIZE = 16
private const val BMP_SIZE = 18
private const val JPEG_FRAME = 9
private const val JPEG_MARK = 0xFF
private val JPEG_FRAMES = (0xC0..0xCF) - setOf(0xC4, 0xC8, 0xCC)

private val ByteArray.isPng get() = startsWith(0x89, 'P'.code, 'N'.code, 'G'.code)
private val ByteArray.isJpeg get() = startsWith(0xFF, 0xD8)
private val ByteArray.isBmp get() = startsWith('B'.code, 'M'.code)

private fun ByteArray.startsWith(vararg bytes: Int) = size >= bytes.size && bytes.indices.all { byte(it) == bytes[it] }

private fun ByteArray.hasTag(at: Int, tag: String) = decodeToString(at, at + tag.length) == tag

private fun ByteArray.byte(at: Int) = this[at].toUByte().toInt()

private fun ByteArray.short(at: Int) = byte(at) shl Byte.SIZE_BITS or byte(at + 1)

private fun ByteArray.int(at: Int) = short(at) shl Short.SIZE_BITS or short(at + 2)

private fun Int.reversedBytes() =
    (0 until Int.SIZE_BYTES).fold(0) { reversed, i -> reversed shl Byte.SIZE_BITS or (this ushr i * Byte.SIZE_BITS).toUByte().toInt() }
