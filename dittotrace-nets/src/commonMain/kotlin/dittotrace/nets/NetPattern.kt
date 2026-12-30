package dittotrace.nets

/** Puts nets in the class [className] by a [pattern] for their names: a name with `*` and `?`, or a regular expression. */
data class NetPattern(val pattern: String, val className: String) {
    /** Whether only a net of just this name fits. */
    val isLiteral: Boolean get() = pattern.isNotEmpty() && pattern.none { it in SPECIAL }

    /**
     * The one net that this names, or null where it stands for all whose names are like it. What else a name has in it than letters and
     * digits means nothing then, but for `*` and `?`, which have a backslash before them.
     */
    val net: String? by lazy(LazyThreadSafetyMode.PUBLICATION) { withoutBackslashes() }

    private fun withoutBackslashes(): String? = buildString {
        var at = 0
        while (at < pattern.length) {
            val isEscaped = pattern[at] == '\\' && pattern.getOrNull(at + 1)?.let { it in MEANT } == true
            if (isEscaped) {
                at++
            } else if (pattern[at] in WILDCARDS) {
                return null
            }
            append(pattern[at++])
        }
    }.takeIf { it.isNotEmpty() }

    /** This for the net [name] in place of the one that it names. */
    fun naming(name: String): NetPattern = when {
        name == net -> this
        pattern == net && name.none { it in WILDCARDS } -> copy(pattern = name)
        else -> copy(pattern = justNaming(name))
    }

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

    companion object {
        private const val SPECIAL = ".*+?^\${}()|[]/\\"
        private const val WILDCARDS = "*?"

        /** What means something in a regular expression. */
        private const val MEANT = ".*+?^\${}()|[]\\"

        /** The pattern that the net [name] fits and no other, whatever is in its name. */
        fun justNaming(name: String): String = buildString {
            for (letter in name) {
                if (letter in MEANT) append('\\')
                append(letter)
            }
        }
    }
}
