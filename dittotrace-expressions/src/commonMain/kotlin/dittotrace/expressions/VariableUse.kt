package dittotrace.expressions

/** What a `${variable}` in a text depends on, so that the text can be worked out again when that changes. */
data class VariableUse(val kind: Kind, val name: String, val rest: String = "") {
    enum class Kind {
        /** A field of the item the text is in, or a variable of the project. */
        LOCAL,

        /** Something of the item called [name], as in `${U1:VALUE}`. */
        OTHER_ITEM,
        TITLE_BLOCK,

        /** Something of the sheet, the file or the day. */
        PLACE,

        /** An operating point of a simulation. */
        OPERATING_POINT,
    }

    companion object {
        private val TITLE_FIELDS =
            setOf("ISSUE_DATE", "REVISION", "TITLE", "COMPANY", "PROJECTNAME", "PAPER", "KICAD_VERSION") + (1..9).map { "COMMENT$it" }
        private val PLACES = setOf("SHEETNAME", "SHEETPATH", "FILENAME", "FILEPATH", "#", "##", "CURRENT_DATE", "LAYER")
        private const val OPERATING_POINT = "OP"

        /** What the inside of a `${variable}` refers to. */
        fun of(token: String): VariableUse {
            val colon = token.indexOf(':')
            return when {
                colon > 0 && colon < token.length - 1 -> {
                    val item = token.substring(0, colon)
                    if (item == OPERATING_POINT) {
                        VariableUse(Kind.OPERATING_POINT, item, token.substring(colon + 1))
                    } else {
                        VariableUse(Kind.OTHER_ITEM, item)
                    }
                }
                token == OPERATING_POINT -> VariableUse(Kind.OPERATING_POINT, token)
                token in TITLE_FIELDS -> VariableUse(Kind.TITLE_BLOCK, token)
                token in PLACES -> VariableUse(Kind.PLACE, token)
                else -> VariableUse(Kind.LOCAL, token)
            }
        }

        /** Every variable in [text], the inner before the outer, and also in braces that are not closed. */
        fun allIn(text: String): List<VariableUse> {
            if (!VariableText.hasVariables(text)) return emptyList()
            val uses = mutableListOf<VariableUse>()
            val open = mutableListOf<Int>()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val isVariable = (c == '$' || c == '@') && i + 1 < text.length && text[i + 1] == '{'
                when {
                    c == '\\' && VariableText.hasVariables(text.substring(i + 1, minOf(i + ESCAPED_START, text.length))) -> {
                        i = afterBraces(text, i + ESCAPED_START)
                        continue
                    }
                    isVariable -> {
                        open += if (c == '$') i + 2 else NOT_A_VARIABLE
                        i++
                    }
                    c == '{' -> open += NOT_A_VARIABLE
                    c == '}' && open.isNotEmpty() -> uses.addToken(text, open.removeAt(open.lastIndex), i)
                }
                i++
            }
            while (open.isNotEmpty()) uses.addToken(text, open.removeAt(open.lastIndex), text.length)
            return uses
        }

        private fun MutableList<VariableUse>.addToken(text: String, start: Int, end: Int) {
            if (start in 0 until end) add(of(text.substring(start, end)))
        }

        private fun afterBraces(text: String, from: Int): Int {
            var depth = 1
            var i = from
            while (i < text.length && depth > 0) {
                if (text[i] == '{') depth++
                if (text[i] == '}') depth--
                i++
            }
            return i
        }

        private const val NOT_A_VARIABLE = -1

        /** The backslash, the sign and the brace that start what is not a variable. */
        private const val ESCAPED_START = 3
    }
}

/** Which items to work out again when something changes. Items are told apart by equality. */
class VariableUsers<T> {
    private val usersOf = mutableMapOf<VariableUse, MutableSet<T>>()
    private val usesOf = mutableMapOf<T, List<VariableUse>>()

    val itemCount: Int get() = usesOf.size

    /** Takes [uses] as all that [item] depends on; none forgets it. */
    fun set(item: T, uses: List<VariableUse>) {
        for (use in usesOf.remove(item).orEmpty()) {
            val users = usersOf[use] ?: continue
            users -= item
            if (users.isEmpty()) usersOf -= use
        }
        val lasting = uses.filter { it.kind != VariableUse.Kind.OPERATING_POINT }
        if (lasting.isEmpty()) return
        usesOf[item] = lasting
        for (use in lasting) usersOf.getOrPut(use) { mutableSetOf() } += item
    }

    fun of(use: VariableUse): Set<T> = usersOf[use].orEmpty()

    fun of(kinds: Set<VariableUse.Kind>): Set<T> = usersOf.filterKeys { it.kind in kinds }.values.flatMapTo(mutableSetOf()) { it }
}
