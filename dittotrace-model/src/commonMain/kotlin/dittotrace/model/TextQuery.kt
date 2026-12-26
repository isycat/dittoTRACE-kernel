package dittotrace.model

/** What to look for in texts. */
class TextQuery(val text: String, val kind: Kind = Kind.PLAIN, val matchesCase: Boolean = false, val isWholeWord: Boolean = false) {
    enum class Kind {
        PLAIN,

        /** `*` stands for any text and `?` for any one character, and the pattern is for all of a text. */
        WILDCARDS,

        /** A regular expression. */
        PATTERN,
    }

    private val pattern: Regex? = try {
        val options = if (matchesCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
        when (kind) {
            Kind.PATTERN -> Regex(text, options)
            Kind.PLAIN -> Regex(Regex.escape(text), options)
            Kind.WILDCARDS -> null
        }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** False for a regular expression that is none. */
    val isRight: Boolean get() = pattern != null || kind == Kind.WILDCARDS

    fun isIn(target: String): Boolean = find(target).isNotEmpty()

    /** Where in [target] it is found, one place after the other. */
    fun find(target: String): List<IntRange> = matches(target).map { it.first }

    /** [target] with [new] in all those places. In [new] for a regular expression, `$1` is what its first group found and `$$` a dollar. */
    fun replace(target: String, new: String): String {
        val found = matches(target)
        if (found.isEmpty()) return target
        return buildString {
            var from = 0
            for ((range, match) in found) {
                append(target, from, range.first)
                append(if (match == null || kind != Kind.PATTERN) new else filled(new, match))
                from = range.last + 1
            }
            append(target, from, target.length)
        }
    }

    private fun matches(target: String): List<Pair<IntRange, MatchResult?>> {
        if (text.isEmpty()) return emptyList()
        if (kind == Kind.WILDCARDS) {
            return if (target.isNotEmpty() && matchesWildcards(text, target, !matchesCase)) listOf(target.indices to null) else emptyList()
        }
        return pattern?.findAll(target).orEmpty().filter { !it.range.isEmpty() && (!isWholeWord || isWord(target, it.range)) }
            .map { it.range to it }.toList()
    }

    private fun isWord(target: String, range: IntRange): Boolean {
        fun isLetter(at: Int) = target.getOrNull(at)?.let { it.isLetterOrDigit() || it == '_' } == true
        return !isLetter(range.first - 1) && !isLetter(range.last + 1)
    }

    private fun filled(new: String, match: MatchResult): String = GROUP.replace(new) { group ->
        group.groupValues[1].let {
            if (it ==
                "$"
            ) {
                it
            } else {
                match.groups.let { all -> it.toInt().takeIf { i -> i < all.size }?.let(all::get)?.value }
            }
        }
            .orEmpty()
    }

    private companion object {
        val GROUP = Regex("\\$(\\$|\\d)")
    }
}
