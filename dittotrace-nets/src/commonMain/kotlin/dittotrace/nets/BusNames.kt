package dittotrace.nets

import dittotrace.model.EscapeFor
import dittotrace.model.escaped

/** A bus of numbered nets, as `D[0..7]`. Its members are `D0` to `D7`. */
data class BusVector(val name: String, val first: Long, val last: Long, private val digits: Int = 0, private val ending: String = "") {
    val size: Long get() = last - first + 1

    /** Whether the numbers of its members start with zeros, so that they are equally long. */
    val hasLeadingZeros: Boolean get() = digits > 0

    val members: Sequence<String> get() = generateSequence(first) { if (it == last) null else it + 1 }.map(::member)

    fun member(number: Long): String = name + number.toString().padStart(digits, '0') + ending

    companion object {
        /** Reads a name with a range, or gives null where [text] is not one. */
        fun parse(text: String): BusVector? = VectorParser(text).parse()
    }
}

/** A bus of nets each with its own name, as `USB{DP DN}`. [nameEnd] is where the braces start in the text it was read from. */
data class BusGroup(val name: String, val members: List<String>, val nameEnd: Int) {
    companion object {
        fun parse(text: String): BusGroup? = GroupParser(text).parse()
    }
}

/** Visits the nets of the bus that [text] names, those of buses in it as well, or [text] itself where it is no bus. */
fun forEachBusMember(text: String, visit: (String) -> Unit) {
    val vector = BusVector.parse(text)
    if (vector != null) return vector.members.forEach(visit)
    val group = BusGroup.parse(text) ?: return visit(text)
    group.members.forEach { forEachBusMember(it, visit) }
}

/** Reads what a name is made of: quoted parts, escaped spaces, and braces that are markup. */
private open class NameParser(protected val text: String) {
    protected var at = 0
    protected var depth = 0
    private var isQuoted = false

    protected val isMarkup get() = at > 0 && text[at - 1] in "_^~"

    /** Takes a character that is quoted, escaped or a quote into [into]; false where the next one is none of these. */
    protected fun takeQuoted(into: StringBuilder): Boolean {
        val c = text[at]
        when {
            c == '"' && !isEscaped() -> isQuoted = !isQuoted
            isQuoted && c == '\\' && at + 1 < text.length -> into.append(text[++at])
            isQuoted -> into.append(c)
            c == '\\' && text.getOrNull(at + 1) == ' ' -> into.append(text[++at])
            else -> return false
        }
        at++
        return true
    }

    protected fun startAgain() {
        isQuoted = false
    }

    private fun isEscaped(): Boolean {
        var start = at
        while (start > 0 && text[start - 1] == '\\') start--
        return (at - start) % 2 == 1
    }
}

private class VectorParser(text: String) : NameParser(text) {
    private val name = StringBuilder()
    private var isNameInMarkup = false
    private var digits = 0
    private var isPadded = false

    fun parse(): BusVector? {
        if (!name() || ++at >= text.length) return null
        val first = number()
        val last = if (take("..")) number() else null
        val ending = if (take("]")) ending() else null
        val isWhole = first != null && last != null && ending != null
        if (!isWhole || first == last) return null
        return BusVector(name.toString(), minOf(first, last), maxOf(first, last), if (isPadded) digits else 0, ending)
    }

    private fun take(mark: String): Boolean = text.startsWith(mark, at).also { if (it) at += mark.length }

    private fun name(): Boolean {
        while (at < text.length) {
            if (takeQuoted(name)) continue
            if (text[at] == '[') break
            val c = text[at]
            val isForbidden = c == ' ' || c == ']' || (c == '{' && !isMarkup)
            if (isForbidden) return false
            if (c == '{') depth++
            if (c == '}') depth--
            name.append(c)
            at++
        }
        if (at < text.length && depth > 0) endMarkup()
        return true
    }

    /** Markup that holds nothing but the range is left out of the members, as in `D_{[0..7]}`. */
    private fun endMarkup() {
        val start = name.lastIndexOf('{')
        if (start <= 0 || name[start - 1] !in "_^~") return
        if (start == name.lastIndex) name.setLength(start - 1) else isNameInMarkup = true
    }

    private fun number(): Long? {
        val start = at
        while (at < text.length && text[at] in '0'..'9') at++
        if (at == start) return null
        digits = maxOf(digits, at - start)
        if (at - start > 1 && text[start] == '0') isPadded = true
        return text.substring(start, at).toLongOrNull()
    }

    private fun ending(): String? {
        val ending = StringBuilder()
        while (at < text.length) {
            val c = text[at++]
            if (c == '}') {
                depth--
            } else if (c !in "+-PN") {
                return null
            }
            if (c != '}' || isNameInMarkup) ending.append(c)
        }
        return if (depth == 0) ending.toString() else null
    }
}

private class GroupParser(text: String) : NameParser(text) {
    private val members = mutableListOf<String>()
    private val member = StringBuilder()

    fun parse(): BusGroup? {
        val name = name() ?: return null
        val nameEnd = at++
        startAgain()
        while (at < text.length) {
            if (takeQuoted(member)) continue
            when (text[at]) {
                '{' -> if (isMarkup) depth++ else return null
                '}' -> {
                    if (depth == 0) {
                        endMember()
                        return BusGroup(name, members, nameEnd)
                    }
                    depth--
                }
                ' ', ',' -> {
                    endMember()
                    at++
                    continue
                }
                else -> Unit
            }
            member.append(text[at++])
        }
        return null
    }

    private fun name(): String? {
        val name = StringBuilder()
        while (at < text.length) {
            if (takeQuoted(name)) continue
            when (text[at]) {
                '{' -> if (isMarkup) depth++ else break
                '}' -> depth--
                ' ', '[', ']' -> return null
                else -> Unit
            }
            name.append(text[at++])
        }
        return if (depth == 0) name.toString() else null
    }

    private fun endMember() {
        if (member.isNotEmpty()) members += escaped(member.toString().replace(" ", "\\ "), EscapeFor.NET_NAME)
        member.clear()
    }
}
