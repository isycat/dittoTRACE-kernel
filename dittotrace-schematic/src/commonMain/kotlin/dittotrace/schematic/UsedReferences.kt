package dittotrace.schematic

/**
 * References that are or were in a design. They are kept as runs of numbers for each prefix. A reference without a number
 * stands as number 0 of its whole text.
 */
class UsedReferences private constructor(private val byPrefix: Map<String, List<IntRange>>) {
    /** How many there are. */
    val size: Long get() = byPrefix.values.sumOf { runs -> runs.sumOf { it.last.toLong() - it.first + 1 } }

    operator fun contains(reference: String): Boolean = parts(reference).let { (prefix, number) -> contains(prefix, number) }

    fun contains(prefix: String, number: Int): Boolean {
        val runs = byPrefix[prefix] ?: return false
        val at = runs.binarySearch { run ->
            when {
                run.last < number -> -1
                run.first > number -> 1
                else -> 0
            }
        }
        return at >= 0
    }

    operator fun plus(reference: String): UsedReferences = this + listOf(reference)

    operator fun plus(references: Iterable<String>): UsedReferences {
        val added = references.map(::parts).filter { (prefix, number) -> !contains(prefix, number) }
        return if (added.isEmpty()) this else withRuns(added.map { (prefix, number) -> prefix to number..number })
    }

    private fun withRuns(added: List<Pair<String, IntRange>>): UsedReferences {
        val all = byPrefix.toMutableMap()
        for ((prefix, runs) in added.groupBy({ it.first }, { it.second })) all[prefix] = joined(all[prefix].orEmpty() + runs)
        return UsedReferences(all)
    }

    override fun equals(other: Any?): Boolean = other is UsedReferences && byPrefix == other.byPrefix

    override fun hashCode(): Int = byPrefix.hashCode()

    /** As project files hold them: `C1-3,R2,TP`. */
    override fun toString(): String = byPrefix.entries.sortedBy { it.key }.joinToString(",") { (prefix, runs) ->
        val name = prefix.replace(Regex("""[\\,-]""")) { "\\" + it.value }
        val numbers = runs.mapNotNull { run ->
            val first = maxOf(run.first, 1)
            when {
                run.last < first -> null
                run.last == first -> "$name$first"
                else -> "$name$first-${run.last}"
            }
        }
        (if (runs.first().first == 0) numbers + name else numbers).joinToString(",")
    }

    companion object {
        val NONE = UsedReferences(emptyMap())

        private val RUN = Regex("""(.*\D)(\d+)-(\d+)""", RegexOption.DOT_MATCHES_ALL)
        private val ONE = Regex("""(.*\D)(\d+)""", RegexOption.DOT_MATCHES_ALL)

        fun of(references: Iterable<String>): UsedReferences = NONE + references

        /** Reads what [toString] writes. Null where a number is none that a reference can have. */
        fun parse(text: String): UsedReferences? {
            val runs = split(text).map { part ->
                val run = RUN.matchEntire(part)
                val one = ONE.matchEntire(part)
                when {
                    run != null -> {
                        val first = number(run.groupValues[2]) ?: return null
                        val last = number(run.groupValues[3]) ?: return null
                        run.groupValues[1] to first..last
                    }
                    one != null -> (number(one.groupValues[2]) ?: return null).let { one.groupValues[1] to it..it }
                    else -> part to 0..0
                }
            }
            return NONE.withRuns(runs.filter { !it.second.isEmpty() })
        }

        private fun number(digits: String): Int? = digits.toIntOrNull()?.takeIf { it > 0 }

        /** The parts between commas. A backslash takes the meaning from the character after it. */
        private fun split(text: String): List<String> {
            if (text.isEmpty()) return emptyList()
            val parts = mutableListOf(StringBuilder())
            var i = 0
            while (i < text.length) {
                when (val c = text[i++]) {
                    '\\' -> if (i < text.length) parts.last().append(text[i++])
                    ',' -> parts += StringBuilder()
                    else -> parts.last().append(c)
                }
            }
            return parts.map { it.toString() }.filter { it.isNotEmpty() }
        }

        private fun parts(reference: String): Pair<String, Int> {
            val prefix = reference.trimEnd { it in '0'..'9' }
            val number = reference.substring(prefix.length).toIntOrNull()
            return if (prefix.isEmpty() || number == null) reference to 0 else prefix to number
        }

        private fun joined(runs: List<IntRange>): List<IntRange> {
            val result = mutableListOf<IntRange>()
            for (run in runs.sortedBy { it.first }) {
                val last = result.lastOrNull()
                if (last != null && run.first <= last.last.toLong() + 1) {
                    result[result.lastIndex] = last.first..maxOf(last.last, run.last)
                } else {
                    result += run
                }
            }
            return result
        }
    }
}
