package dittotrace.nets

/** Puts nets in the class [className] by a [pattern] for their names: a name with `*` and `?`, or a regular expression. */
data class NetPattern(val pattern: String, val className: String) {
    /** Whether only a net of just this name fits. */
    internal val isLiteral: Boolean get() = pattern.isNotEmpty() && pattern.none { it in SPECIAL }

    /** What every name that fits starts with, whichever way the pattern is read. */
    private val start: String = when {
        '|' in pattern -> ""
        else -> pattern.removePrefix("^").takeWhile { it !in SPECIAL }.let { plain ->
            if (pattern.removePrefix("^").getOrNull(plain.length)?.let { it in "*?{" } == true) plain.dropLast(1) else plain
        }
    }

    private val expression: Regex? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val anchored = (if (pattern.startsWith("^")) "" else "^") + pattern + (if (pattern.endsWith("$")) "" else "$")
        runCatching { Regex(anchored) }.getOrNull()
    }

    fun matches(net: String): Boolean = when {
        isLiteral -> net == pattern
        !net.startsWith(start) -> false
        else -> fitsWildcards(net) || expression?.find(net)?.range?.first == 0
    }

    private fun fitsWildcards(net: String): Boolean {
        var at = 0
        var p = 0
        var star = -1
        var afterStar = 0
        while (at < net.length) {
            when {
                p < pattern.length && pattern[p] == '*' -> {
                    star = p++
                    afterStar = at
                }
                p < pattern.length && (pattern[p] == '?' || pattern[p] == net[at]) -> {
                    p++
                    at++
                }
                star >= 0 -> {
                    p = star + 1
                    at = ++afterStar
                }
                else -> return false
            }
        }
        return pattern.substring(p).all { it == '*' }
    }

    private companion object {
        const val SPECIAL = ".*+?^\${}()|[]/\\"
    }
}
