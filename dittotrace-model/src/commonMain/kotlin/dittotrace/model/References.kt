package dittotrace.model

/** The letters of a component's [reference]: `IC` of IC21 and of `IC?`. */
fun referencePrefix(reference: String): String = reference.trimEnd { it == '?' || it.isDecimal() }

/** [reference] with a question mark for its number. */
fun withoutNumber(reference: String): String = referencePrefix(reference) + "?"

/** The number of [reference], -1 where it has none or text after it. */
fun referenceNumber(reference: String): Int {
    val start = reference.indexOfFirst(Char::isDecimal)
    return if (start < 0) -1 else reference.substring(start).toLongOrNull()?.toInt() ?: -1
}

/** A reference and what is added to it, such as the name of the channel it is in. */
data class SuffixedReference(val reference: String, val suffix: String) {
    override fun toString(): String = reference + suffix
}

/** [references] as a short list: runs of numbers become `R1-R3`. A run never goes from one suffix into another. */
fun listReferences(references: List<SuffixedReference>, delimiter: String, runMark: String): String {
    val bySuffix = references.groupBy { it.suffix }.values.flatten()
    val parts = mutableListOf<String>()
    var i = 0
    while (i < bySuffix.size) {
        val first = bySuffix[i]
        val prefix = referencePrefix(first.reference)
        val number = first.reference.substring(prefix.length).toLongOrNull()
        val longest = if (runMark.isEmpty()) 2 else bySuffix.size
        var length = 1
        while (number != null && length < longest && i + length < bySuffix.size) {
            val next = bySuffix[i + length]
            val isNext = next.suffix == first.suffix && referencePrefix(next.reference) == prefix &&
                next.reference.substring(prefix.length).toLongOrNull() == number + length
            if (!isNext) break
            length++
        }
        val last = bySuffix[i + length - 1]
        when {
            length == 1 -> parts += "$first"
            length == 2 -> parts += listOf("$first", "$last")
            else -> parts += "$first$runMark$last"
        }
        i += length
    }
    return parts.joinToString(delimiter)
}

/** Whether the kernel made up [net]'s name because the design gives it none. */
fun isGeneratedNetName(net: String): Boolean = net.startsWith("unconnected-(") || net.startsWith("Net-(")
