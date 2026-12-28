package dittotrace.testkit

import kotlin.math.round

/** The lists of a file of KiCad as texts, those in each list in an order of their own unless that says something. */
class SyntaxLists(file: ByteArray) {
    private val tokens = TOKEN.findAll(file.decodeToString()).map { it.value }.toList()
    private var at = 2

    /** The words that lists begin with, but for those that generators and others name what they hold with. */
    val words: Set<String> get() = found

    private val found = HashSet<String>()

    val all: List<String> = ArrayList<String>().also { all ->
        while (tokens[at] == "(") {
            at++
            all += list()
        }
    }.sorted()

    private fun list(isNamedFreely: Boolean = false): String {
        val head = tokens[at++]
        if (!isNamedFreely) found += head
        val texts = StringBuilder(head)
        val inner = ArrayList<String>()
        while (tokens[at] != ")") {
            if (tokens[at] == "(") {
                at++
                inner += list(isNamedFreely = head == "generated")
            } else {
                texts.append(' ').append(tokens[at++].let { word -> word.toDoubleOrNull()?.let(::rounded) ?: word })
            }
        }
        at++
        if (head !in IN_ORDER) inner.sort()
        return "($texts${inner.joinToString("") { "\n" + it.prependIndent("  ") }})"
    }

    /** Where something is on the board can be rounded in two ways. */
    private fun rounded(value: Double) = (round(value / STEP) * STEP + 0.0).toString()

    /** What only this file has, and what only [other] has. */
    fun differences(other: SyntaxLists): Pair<List<String>, List<String>> {
        val count = all.groupingBy { it }.eachCount().toMutableMap()
        val new = other.all.filter { list ->
            val left = count[list] ?: 0
            if (left > 0) count[list] = left - 1
            left == 0
        }
        return count.flatMap { (list, left) -> List(left) { list } } to new
    }

    private companion object {
        const val STEP = 1e-5
        val TOKEN = Regex("""\(|\)|"(\\.|[^"\\])*+"|[^\s()"]+""")
        val IN_ORDER = setOf("pts", "stackup", "layers")
    }
}
