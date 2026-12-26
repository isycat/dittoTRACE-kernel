package dittotrace.drawing.files

/** An element of an XML file; [name] and the names of [attributes] without what stands before a colon. */
internal class XmlElement(val name: String, val attributes: Map<String, String>) {
    val children = ArrayList<XmlElement>()
    var text = ""

    fun all(): Sequence<XmlElement> = sequence {
        yield(this@XmlElement)
        for (child in children) yieldAll(child.all())
    }
}

/** The outermost element of [text]. A file that makes no sense throws an [IllegalArgumentException]. */
internal fun parseXml(text: String): XmlElement = XmlParser(text).parse()

private class XmlParser(private val text: String) {
    private var at = 0
    private val open = ArrayList<XmlElement>()
    private var root: XmlElement? = null

    fun parse(): XmlElement {
        while (true) {
            val next = text.indexOf('<', at)
            if (next < 0) break
            open.lastOrNull()?.let { it.text += text.substring(at, next).unescaped() }
            at = next
            when {
                text.startsWith("<!--", at) -> skipTo("-->")
                text.startsWith(CDATA, at) -> {
                    val end = text.indexOf("]]>", at).takeIf { it >= 0 } ?: text.length
                    open.lastOrNull()?.let { it.text += text.substring(at + CDATA.length, end) }
                    skipTo("]]>")
                }
                text.startsWith("<?", at) -> skipTo("?>")
                text.startsWith("<!", at) -> skipDeclaration()
                text.startsWith("</", at) -> {
                    skipTo(">")
                    open.removeLastOrNull()
                }
                else -> element()
            }
        }
        return requireNotNull(root) { "It has no elements." }
    }

    private fun skipTo(end: String) {
        val found = text.indexOf(end, at)
        at = if (found < 0) text.length else found + end.length
    }

    /** A document type can hold others within brackets. */
    private fun skipDeclaration() {
        val inside = text.indexOf('[', at)
        val end = text.indexOf('>', at)
        skipTo(if (inside in 0 until end) "]>" else ">")
    }

    private fun element() {
        at++
        val name = word()
        val attributes = HashMap<String, String>()
        while (true) {
            skipSpace()
            if (at >= text.length || text[at] == '>' || text[at] == '/') break
            val key = word()
            skipSpace()
            require(key.isNotEmpty() && text.getOrNull(at) == '=') { "It is not an XML file: an attribute of <$name> has no value." }
            at++
            skipSpace()
            val quote = text.getOrNull(at)
            val end = if (quote == '"' || quote == '\'') text.indexOf(quote, at + 1) else -1
            require(end >= 0) { "It is not an XML file: a value in <$name> does not end." }
            val value = text.substring(at + 1, end).unescaped()
            // What a prefix sets apart gives way to a plain name.
            if (':' in key) attributes.getOrPut(key.substringAfter(':')) { value } else attributes[key] = value
            at = end + 1
        }
        val element = XmlElement(name.substringAfter(':'), attributes)
        open.lastOrNull()?.children?.add(element)
        if (root == null) root = element
        if (text.getOrNull(at) != '/') open += element
        skipTo(">")
    }

    private fun skipSpace() {
        while (at < text.length && text[at].isWhitespace()) at++
    }

    private fun word(): String {
        val start = at
        while (at < text.length && !text[at].isWhitespace() && text[at] !in "=/>") at++
        return text.substring(start, at)
    }

    private fun String.unescaped(): String = if ('&' !in this) {
        this
    } else {
        ENTITY.replace(this) { match ->
            val name = match.groupValues[1]
            val code = when {
                name.startsWith("#x") -> name.drop(2).toIntOrNull(HEXADECIMAL)
                name.startsWith("#") -> name.drop(1).toIntOrNull()
                else -> null
            }
            if (code != null) "${code.toChar()}" else NAMED[name] ?: match.value
        }
    }

    private companion object {
        const val CDATA = "<![CDATA["
        const val HEXADECIMAL = 16
        val ENTITY = Regex("&([#\\w]+);")
        val NAMED = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'")
    }
}
