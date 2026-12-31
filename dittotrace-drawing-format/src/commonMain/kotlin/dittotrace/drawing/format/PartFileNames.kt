package dittotrace.drawing.format

import dittotrace.packing.murmurHash

private const val LONGEST_NAME = 48
private const val SHORTEST_SUM = 4

/** A name for a new file of a part called [name], with as much of the sum of its [content] as it takes for the file to be free. */
fun partFileName(name: String, content: ByteArray, isFree: (String) -> Boolean): String {
    val start = slugOf(name).take(LONGEST_NAME).trimEnd('-').ifEmpty { "part" }
    val sum = murmurHash(content, 0).lowercase()
    return (SHORTEST_SUM..sum.length).map { "${start}_${sum.take(it)}" }.first(isFree)
}

/** [text] in small letters and digits, with a dash for each run of anything else, so that it is a safe name for a file anywhere. */
internal fun slugOf(text: String): String = buildString {
    for (c in text.lowercase()) {
        if (c in 'a'..'z' || c in '0'..'9') {
            append(c)
        } else if (isNotEmpty() && last() != '-') {
            append('-')
        }
    }
}.trim('-')
