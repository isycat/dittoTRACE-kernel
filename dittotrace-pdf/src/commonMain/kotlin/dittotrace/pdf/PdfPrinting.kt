package dittotrace.pdf

import dittotrace.syntax.ByteSink

/**
 * This file, as [pdfFile] made it, so that a program that shows it asks at once how to print it. Those that can't do that only show it.
 * What was in it stays where it is, and what is new follows, as PDF has it for changes.
 */
fun ByteArray.askingToPrint(): ByteArray {
    // One letter for each byte, so that places in the text are those in the file.
    val end = (size - LONGEST_END).coerceAtLeast(0).let { from -> CharArray(size - from) { Char(this[from + it].toUByte().toInt()) } }
        .concatToString().substringAfterLast("trailer\n")
    val before = end.substringAfter("startxref\n").substringBefore('\n').toInt()
    val catalog = end.substringAfter("/Root ").substringBefore(' ').toInt()
    // The list has two lines ahead of the first place, the object 0.
    val row = before + "xref\n0 ${end.substringAfter("/Size ").substringBefore(' ')}\n".length + catalog * ROW
    val place = decodeToString(row, row + PLACE_DIGITS).toInt()
    val body = decodeToString(place, indexOfEnd(place))
    val sink = ByteSink()
    sink.bytes(this)
    val placeNow = sink.size
    sink.ascii(body.removeSuffix(">>") + "/OpenAction << /S /Named /N /Print >> >>\nendobj\n")
    val list = sink.size
    sink.ascii("xref\n$catalog 1\n${placeOfObject(placeNow)}")
    sink.ascii(end.substringBefore(" >>").let { "trailer\n$it /Prev $before >>\nstartxref\n$list\n%%EOF\n" })
    return sink.toByteArray()
}

/** Where the object that begins at [from] has its last line. */
private fun ByteArray.indexOfEnd(from: Int): Int {
    val last = "\nendobj".encodeToByteArray()
    return (from until size).first { at -> last.indices.all { this[at + it] == last[it] } }
}

/** More than the end of a file takes up. */
private const val LONGEST_END = 200

/** The letters that the list of objects has for each. */
private const val ROW = 20
