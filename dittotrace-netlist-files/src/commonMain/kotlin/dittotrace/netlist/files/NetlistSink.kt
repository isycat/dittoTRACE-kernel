package dittotrace.netlist.files

import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

/** Takes the elements of a netlist: the attributes of each come before its text and the elements in it. */
internal interface NetlistSink {
    fun open(name: String)
    fun attribute(name: String, value: String)
    fun text(value: String)
    fun close()
}

internal inline fun NetlistSink.element(name: String, vararg attributes: Pair<String, String>, content: () -> Unit = {}) {
    open(name)
    for ((key, value) in attributes) attribute(key, value)
    content()
    close()
}

/** An element with nothing in it but a text, or nothing at all where that is empty. */
internal fun NetlistSink.element(name: String, text: String, vararg attributes: Pair<String, String>) =
    element(name, *attributes) { if (text.isNotEmpty()) text(text) }

/** Writes elements as KiCad's bracketed lists. */
internal class SyntaxSink(private val writer: SyntaxWriter) : NetlistSink {
    override fun open(name: String) = writer.open(name)

    override fun attribute(name: String, value: String) = writer.list(name) { string(value) }

    override fun text(value: String) = writer.string(value)

    override fun close() = writer.close()
}

/** Writes elements as XML, two spaces deeper for each level. */
internal class XmlSink : NetlistSink {
    private class Level(val name: String) {
        var hasContent = false
        var hasElements = false
    }

    private val out = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    private val levels = ArrayDeque<Level>()

    override fun open(name: String) {
        levels.lastOrNull()?.let {
            if (!it.hasContent) out.append('>')
            it.hasContent = true
            it.hasElements = true
            breakLine()
        }
        out.append('<').append(name)
        levels += Level(name)
    }

    override fun attribute(name: String, value: String) {
        out.append(' ').append(name).append("=\"").append(escaped(value, isAttribute = true)).append('"')
    }

    override fun text(value: String) {
        val level = levels.last()
        if (!level.hasContent) out.append('>')
        level.hasContent = true
        out.append(escaped(value, isAttribute = false))
    }

    override fun close() {
        val level = levels.removeLast()
        if (!level.hasContent) {
            out.append("/>")
            return
        }
        if (level.hasElements) breakLine()
        out.append("</").append(level.name).append('>')
    }

    private fun breakLine() {
        out.append('\n')
        repeat(levels.size) { out.append("  ") }
    }

    private fun escaped(text: String, isAttribute: Boolean): String {
        if (text.none { it in "<>&\r\"\t\n" }) return text
        return buildString(text.length + ROOM) {
            for (c in text) {
                when {
                    c == '<' -> append("&lt;")
                    c == '>' -> append("&gt;")
                    c == '&' -> append("&amp;")
                    c == '\r' -> append("&#xD;")
                    isAttribute && c == '"' -> append("&quot;")
                    isAttribute && c == '\t' -> append("&#x9;")
                    isAttribute && c == '\n' -> append("&#xA;")
                    else -> append(c)
                }
            }
        }
    }

    override fun toString(): String = "$out\n"

    private companion object {
        const val ROOM = 16
    }
}
