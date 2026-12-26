package dittotrace.files

import dittotrace.syntax.SyntaxError
import dittotrace.syntax.parseDouble

/** A value of a JSON file. */
sealed interface Json {
    data object Null : Json

    data class Flag(val value: Boolean) : Json

    data class Text(val value: String) : Json

    /** A number as it is written, so that none is rounded on the way through. */
    data class Number(val text: String) : Json {
        val value: Double get() = parseDouble(text) ?: 0.0
    }

    data class Array(val items: List<Json>) : Json

    data class Object(val members: Map<String, Json>) : Json {
        /** The member at a [path] of names with points between them. */
        operator fun get(path: String): Json? {
            members[path]?.let { return it }
            val name = path.substringBefore('.')
            return if (name == path) null else (members[name] as? Object)?.get(path.substringAfter('.'))
        }

        fun text(path: String): String? = (this[path] as? Text)?.value

        fun flag(path: String): Boolean? = (this[path] as? Flag)?.value

        fun number(path: String): Double? = (this[path] as? Number)?.value

        fun whole(path: String): Int? = (this[path] as? Number)?.let { it.text.toIntOrNull() ?: it.value.toInt() }

        fun list(path: String): List<Json> = (this[path] as? Array)?.items.orEmpty()

        fun members(path: String): Map<String, Json> = (this[path] as? Object)?.members.orEmpty()

        /** This with [value] as the member at [path], and with the objects on the way there. */
        fun with(path: String, value: Json): Object {
            val name = path.substringBefore('.')
            if (name == path) return Object(members + (name to value))
            val inner = members[name] as? Object ?: Object(emptyMap())
            return Object(members + (name to inner.with(path.substringAfter('.'), value)))
        }

        /** This without the member at [path]. */
        fun without(path: String): Object {
            val name = path.substringBefore('.')
            if (name == path) return Object(members - name)
            val inner = members[name] as? Object ?: return this
            return Object(members + (name to inner.without(path.substringAfter('.'))))
        }
    }

    companion object {
        fun parse(text: String): Json = JsonParser(text).parse()

        fun of(value: Int): Number = Number(value.toString())
    }
}

/** The text of the value, each member on a line of its own, and in the order of their names where that [isSorted]. */
fun Json.format(isSorted: Boolean = true): String = buildString { append(this@format, 0, isSorted) }

private fun StringBuilder.append(json: Json, depth: Int, isSorted: Boolean) {
    when (json) {
        Json.Null -> append("null")
        is Json.Flag -> append(json.value)
        is Json.Number -> append(json.text)
        is Json.Text -> quoted(json.value)
        is Json.Array -> block('[', ']', json.items, depth) { append(it, depth + 1, isSorted) }
        is Json.Object -> {
            val members = json.members.entries.toList()
            block('{', '}', if (isSorted) members.sortedBy { it.key } else members, depth) { (name, value) ->
                quoted(name)
                append(": ")
                append(value, depth + 1, isSorted)
            }
        }
    }
}

private inline fun <T> StringBuilder.block(open: Char, close: Char, items: List<T>, depth: Int, write: (T) -> Unit) {
    append(open)
    items.forEachIndexed { index, item ->
        append(if (index == 0) "\n" else ",\n")
        repeat(depth + 1) { append("  ") }
        write(item)
    }
    if (items.isNotEmpty()) {
        append('\n')
        repeat(depth) { append("  ") }
    }
    append(close)
}

private val ESCAPES = mapOf('"' to "\\\"", '\\' to "\\\\", '\b' to "\\b", '\u000c' to "\\f", '\n' to "\\n", '\r' to "\\r", '\t' to "\\t")

private fun StringBuilder.quoted(text: String) {
    append('"')
    for (c in text) {
        val escape = ESCAPES[c]
        if (escape != null) {
            append(escape)
        } else if (c < ' ') {
            append("\\u" + c.code.toString(HEX).padStart(ESCAPED_DIGITS, '0'))
        } else {
            append(c)
        }
    }
    append('"')
}

private const val HEX = 16
private const val ESCAPED_DIGITS = 4

/** Reads JSON, and passes over comments as KiCad does. */
private class JsonParser(private val text: String) {
    private var at = 0

    fun parse(): Json {
        val value = value(0)
        space()
        if (at < text.length) fail("unexpected text after the end")
        return value
    }

    private fun fail(reason: String): Nothing {
        val before = text.take(at)
        throw SyntaxError(reason, before.count { it == '\n' } + 1, at - before.lastIndexOf('\n'))
    }

    private fun space() {
        while (at < text.length) {
            at = when {
                text[at] in " \t\r\n\uFEFF" -> at + 1
                text.startsWith("//", at) -> end("\n") ?: text.length
                text.startsWith("/*", at) -> (end("*/") ?: fail("open comment")) + 2
                else -> return
            }
        }
    }

    private fun end(mark: String): Int? = text.indexOf(mark, at).takeIf { it >= 0 }

    private fun next(): Char {
        space()
        return text.getOrNull(at) ?: fail("unexpected end")
    }

    private fun value(depth: Int): Json {
        if (depth > DEEPEST) fail("nested too deep")
        return when (next()) {
            '{' -> obj(depth)
            '[' -> array(depth)
            '"' -> Json.Text(string())
            't' -> word("true", Json.Flag(true))
            'f' -> word("false", Json.Flag(false))
            'n' -> word("null", Json.Null)
            else -> number()
        }
    }

    private fun word(word: String, value: Json): Json {
        if (!text.startsWith(word, at)) fail("unexpected text")
        at += word.length
        return value
    }

    private fun number(): Json {
        val match = NUMBER.matchAt(text, at) ?: fail("unexpected text")
        at = match.range.last + 1
        return Json.Number(match.value)
    }

    private fun obj(depth: Int): Json {
        val members = LinkedHashMap<String, Json>()
        list('}') {
            if (next() != '"') fail("expected a name")
            val name = string()
            if (next() != ':') fail("expected ':'")
            at++
            members[name] = value(depth + 1)
        }
        return Json.Object(members)
    }

    private fun array(depth: Int): Json {
        val items = mutableListOf<Json>()
        list(']') { items += value(depth + 1) }
        return Json.Array(items)
    }

    private inline fun list(end: Char, item: () -> Unit) {
        at++
        if (next() == end) {
            at++
            return
        }
        while (true) {
            item()
            val c = next()
            at++
            if (c == end) return
            if (c != ',') fail("expected ',' or '$end'")
        }
    }

    private fun string(): String {
        val result = StringBuilder()
        at++
        while (true) {
            val c = text.getOrNull(at++) ?: fail("open string")
            when {
                c == '"' -> return result.toString()
                c < ' ' -> fail("control character in a string")
                c != '\\' -> result.append(c)
                else -> result.append(escape())
            }
        }
    }

    private fun escape(): Char {
        val c = text.getOrNull(at++) ?: fail("open string")
        if (c == '/') return c
        if (c != 'u') return ESCAPES.entries.find { it.value[1] == c }?.key ?: fail("unknown escape")
        val code = text.substring(at, minOf(at + CODE_DIGITS, text.length))
        if (code.length < CODE_DIGITS) fail("unknown escape")
        at += CODE_DIGITS
        return code.toIntOrNull(HEX)?.toChar() ?: fail("unknown escape")
    }

    private companion object {
        const val DEEPEST = 512
        const val CODE_DIGITS = 4
        val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
    }
}
