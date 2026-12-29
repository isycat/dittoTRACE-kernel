package dittotrace.pdf

import dittotrace.maths.rounded
import dittotrace.packing.Deflate
import dittotrace.syntax.ByteSink
import kotlin.math.abs

/** The numbered objects that a PDF file is made of, and where each of them begins. */
internal class PdfObjects {
    private val sink = ByteSink().also { sink ->
        sink.ascii("%PDF-1.5\n%")
        // Bytes that no text has, so that programs do not take the file for one.
        repeat(MARKS) { sink.byte(MARK) }
        sink.ascii("\n")
    }

    /** Where each object begins, or 0 for one that is only reserved. The first is the head of the list. */
    private val places = arrayListOf(0)

    /** A number for an object that comes later. */
    fun reserve(): Int = places.size.also { places += 0 }

    fun put(number: Int, body: String) = put(number) { sink.ascii(body) }

    fun add(body: String): Int = reserve().also { put(it, body) }

    /** Adds [data], packed, with what [about] says of it. */
    fun addStream(about: String, data: ByteArray): Int = addPacked("$about /Filter /FlateDecode".trim(), Deflate.packWithSum(data))

    /** Adds [data] that is packed already, in the way that [about] says. */
    fun addPacked(about: String, data: ByteArray): Int = reserve().also { number ->
        put(number) {
            sink.ascii("<< $about /Length ${data.size} >>\nstream\n")
            sink.bytes(data)
            sink.ascii("\nendstream")
        }
    }

    private inline fun put(number: Int, write: () -> Unit) {
        places[number] = sink.size
        sink.ascii("$number 0 obj\n")
        write()
        sink.ascii("\nendobj\n")
    }

    fun file(catalog: Int, info: Int): ByteArray {
        val start = sink.size
        sink.ascii("xref\n0 ${places.size}\n0000000000 65535 f \n")
        for (place in places.drop(1)) sink.ascii(placeOfObject(place))
        sink.ascii("trailer\n<< /Size ${places.size} /Root $catalog 0 R /Info $info 0 R >>\nstartxref\n$start\n%%EOF\n")
        return sink.toByteArray()
    }

    private companion object {
        const val MARKS = 4
        const val MARK = 0xE2
    }
}

/** The line that says at which byte an object begins. */
internal fun placeOfObject(place: Int): String = "${place.toString().padStart(PLACE_DIGITS, '0')} 00000 n \n"

internal const val PLACE_DIGITS = 10

/** [value] with [places] decimals at most, and never with an exponent, which PDF does not know. */
internal fun pdfNumber(value: Double, places: Int = 4): String {
    val scale = (1..places).fold(1L) { power, _ -> power * TEN }
    val whole = (abs(value) * scale).let { if (it < Int.MAX_VALUE) it.rounded().toLong() else it.toLong() }
    val rest = (whole % scale).toString().padStart(places, '0').trimEnd('0')
    val digits = (whole / scale).toString() + if (rest.isEmpty()) "" else ".$rest"
    return if (value < 0 && whole != 0L) "-$digits" else digits
}

/** A text of the file: plain where it is ASCII, and else in UTF-16. */
internal fun pdfText(text: String): String = if (text.all { it in ' '..'~' }) {
    "(" + text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)") + ")"
} else {
    "<FEFF" + text.toHex() + ">"
}

/** The UTF-16 units of this text, four digits each. */
internal fun String.toHex(): String = map { it.code.toString(HEX).uppercase().padStart(Char.SIZE_BYTES * 2, '0') }.joinToString("")

/** The time `2026-01-31T12:00:00+01:00` as `D:20260131120000+01'00'`. */
internal fun pdfTime(time: String): String {
    val clock = time.take(SECONDS_END).filter { it.isDigit() }
    val zone = time.drop(SECONDS_END).trimStart('.', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
    return "D:$clock" + if (zone.isEmpty() || zone == "Z") "Z" else zone.replace(':', '\'') + "'"
}

private const val TEN = 10
private const val HEX = 16

/** Where the seconds of a time end. */
private const val SECONDS_END = 19
