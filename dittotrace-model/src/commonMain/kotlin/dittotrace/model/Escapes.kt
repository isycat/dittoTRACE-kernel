package dittotrace.model

/** Where a text is going, which decides the characters it writes as words in braces. */
enum class EscapeFor(internal val words: Map<Char, String>) {
    NET_NAME(mapOf('/' to "{slash}", '\n' to "", '\r' to "")),
    LIBRARY_ID(mapOf('\\' to "{backslash}", '<' to "{lt}", '>' to "{gt}", ':' to "{colon}", '"' to "{dblquote}", '\n' to "", '\r' to "")),
    LEGACY_LIBRARY_ID(LIBRARY_ID.words + ('/' to "{slash}")),
    QUOTED(mapOf('"' to "{dblquote}")),
    LINE(mapOf('\n' to "{return}", '\r' to "{return}")),
    FILE_NAME(
        mapOf(
            '/' to "{slash}", '\\' to "{backslash}", '"' to "{dblquote}", '<' to "{lt}", '>' to "{gt}", '|' to "{bar}", ':' to "{colon}",
            '\t' to "{tab}", '\n' to "{return}", '\r' to "{return}",
        ),
    ),
    NO_SPACE(mapOf(' ' to "{space}")),
    CSV(mapOf(',' to "{comma}", '\n' to "{return}", '\r' to "{return}")),
    REGEX(".^$*+?{}()[]~|\\".associateWith { "\\$it" }),
}

/** [text] with the characters [use] cannot have written as words. */
fun escaped(text: String, use: EscapeFor): String {
    if (text.none { it in use.words }) return text
    return buildString(text.length * 2) { for (c in text) use.words[c]?.let(::append) ?: append(c) }
}

private val ESCAPED_CHARACTERS = mapOf(
    "dblquote" to "\"", "quote" to "'", "lt" to "<", "gt" to ">", "backslash" to "\\", "slash" to "/", "bar" to "|", "comma" to ",",
    "colon" to ":", "space" to " ", "dollar" to "$", "tab" to "\t", "return" to "\n", "brace" to "{",
)

private const val SHORTEST_ESCAPE = 3

/** Undoes [escaped]. Braces that follow `$`, `~`, `^` or `_` belong to variables and markup and stay. */
fun unescaped(text: String): String {
    if (text.length < SHORTEST_ESCAPE || '{' !in text) return text
    return buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '{') {
                append(c)
                i++
                continue
            }
            val end = closingBrace(text, i)
            val word = text.substring(i + 1, end)
            val isMarkup = i > 0 && text[i - 1] in "$~^_"
            when {
                end == text.length -> append('{').append(unescaped(word))
                !isMarkup && word in ESCAPED_CHARACTERS -> append(ESCAPED_CHARACTERS[word])
                else -> append('{').append(unescaped(word)).append('}')
            }
            i = end + 1
        }
    }
}

/** Where the brace opened at [open] is closed; the end of [text] where it is not. */
internal fun closingBrace(text: String, open: Int): Int {
    var depth = 0
    for (i in open until text.length) {
        if (text[i] == '{') depth++
        if (text[i] == '}' && --depth == 0) return i
    }
    return text.length
}

/** [text], in which `~` starts and ends a bar over the letters, in the form with braces: `~{RESET}`. */
fun withBracedOverbars(text: String): String {
    if (text == "~" || '~' !in text) return text
    return buildString {
        var isOver = false
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            val next = text.getOrNull(i)
            when {
                c == '~' && next == '~' -> {
                    val isBrace = text.getOrNull(i + 1) == '{'
                    append(if (isBrace) "~~{}" else "~")
                    if (!isBrace) i++
                }
                c == '~' && next == '{' -> return text
                c == '~' -> {
                    append(if (isOver) "}" else "~{")
                    isOver = !isOver
                }
                else -> {
                    if (isOver && c in " })") {
                        append('}')
                        isOver = false
                    }
                    append(c)
                }
            }
        }
        if (isOver) append('}')
    }
}
