package dittotrace.drawing

import dittotrace.geometry.Point
import dittotrace.maths.rounded
import kotlin.math.abs

/** The pixels in a unit of length that a picture file asks for. */
class PictureDensity internal constructor(private val pixels: Double, private val unitsPerInch: Double) {
    val perInch: Int get() = if (pixels > 1.0) (pixels * unitsPerInch).rounded() else PLAIN

    /** What versions of KiCad that dropped the fraction of [pixels] took it for. */
    val perInchOfWholePixels: Int get() = pixels.toInt().let { if (it > 1) (it * unitsPerInch).rounded() else perInch }

    companion object {
        const val PLAIN = 300
        private const val CENTIMETRES = 2.54
        private const val PNG_CHUNKS = 8
        private const val PNG_CHUNK_FRAME = 12
        private const val JPEG_APP0 = 0xE0
        private const val JPEG_SCAN = 0xDA
        private const val BMP_DENSITY = 38

        fun of(file: ByteArray): PictureDensity = when {
            file.isPng -> ofPng(file)
            file.isJpeg -> ofJpeg(file)
            file.isBmp && file.size >= BMP_DENSITY + Int.SIZE_BYTES ->
                PictureDensity(file.int(BMP_DENSITY).reversedBytes() / 100.0, CENTIMETRES)
            else -> null
        } ?: PictureDensity(0.0, 1.0)

        /** Looks for the chunk `pHYs`, which gives pixels in a metre where its last byte is 1. */
        private fun ofPng(file: ByteArray): PictureDensity? {
            var at = PNG_CHUNKS
            while (at + PNG_CHUNK_FRAME <= file.size) {
                val size = file.int(at)
                if (size < 0 || size > file.size - at - PNG_CHUNK_FRAME) return null
                if (size == 9 && file.decodeToString(at + 4, at + 8) == "pHYs") {
                    val pixels = file.int(at + 8)
                    val isMetric = file[at + 16].toInt() == 1
                    return if (isMetric) PictureDensity(pixels / 100.0, CENTIMETRES) else PictureDensity(pixels.toDouble(), 1.0)
                }
                at += size + PNG_CHUNK_FRAME
            }
            return null
        }

        /** Looks for the segment `JFIF` before the picture itself. */
        private fun ofJpeg(file: ByteArray): PictureDensity? {
            var at = 2
            while (at + 4 <= file.size && file.byte(at) == 0xFF && file.byte(at + 1) != JPEG_SCAN) {
                val size = file.short(at + 2)
                if (file.byte(at + 1) == JPEG_APP0 && size >= 14 && at + 16 <= file.size && file.decodeToString(at + 4, at + 8) == "JFIF") {
                    return PictureDensity(file.short(at + 12).toDouble(), if (file.byte(at + 11) == 2) CENTIMETRES else 1.0)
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
    while (at + JPEG_FRAME <= file.size && file.byte(at) == 0xFF) {
        val kind = file.byte(at + 1)
        if (kind in 0xC0..0xCF && kind != 0xC4 && kind != 0xC8 && kind != 0xCC) return Point(file.short(at + 7), file.short(at + 5))
        at += 2 + file.short(at + 2)
    }
    return null
}

private const val PNG_SIZE = 16
private const val BMP_SIZE = 18
private const val JPEG_FRAME = 9

private val ByteArray.isPng get() = startsWith(0x89, 'P'.code, 'N'.code, 'G'.code)
private val ByteArray.isJpeg get() = startsWith(0xFF, 0xD8)
private val ByteArray.isBmp get() = startsWith('B'.code, 'M'.code)

private fun ByteArray.startsWith(vararg bytes: Int) = size >= bytes.size && bytes.indices.all { byte(it) == bytes[it] }

private fun ByteArray.byte(at: Int) = this[at].toInt() and 0xFF

private fun ByteArray.short(at: Int) = byte(at) shl 8 or byte(at + 1)

private fun ByteArray.int(at: Int) = short(at) shl 16 or short(at + 2)

private fun Int.reversedBytes() = (this ushr 24) or (this ushr 8 and 0xFF00) or (this shl 8 and 0xFF0000) or (this shl 24)
