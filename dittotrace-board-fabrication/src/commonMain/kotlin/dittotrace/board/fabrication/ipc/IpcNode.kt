package dittotrace.board.fabrication.ipc

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.syntax.ByteSink

/** An element of the file, with what is said of it and what is in it. */
internal open class IpcNode(val name: String) {
    private val attributes = ArrayList<String>()
    val children = ArrayList<IpcNode>()

    fun set(name: String, value: String): IpcNode {
        attributes += name
        attributes += value
        return this
    }

    operator fun get(name: String): String? =
        (0 until attributes.size step 2).firstOrNull { attributes[it] == name }?.let { attributes[it + 1] }

    fun add(node: IpcNode): IpcNode {
        children += node
        return node
    }

    /** Adds an element called [name] of which these [attributes] are said. */
    fun add(name: String, vararg attributes: Pair<String, String>): IpcNode {
        val node = add(IpcNode(name))
        for ((key, value) in attributes) node.set(key, value)
        return node
    }

    open fun write(sink: ByteSink, depth: Int, measure: IpcMeasure) {
        sink.indent(depth)
        sink.ascii("<$name")
        for (i in 0 until attributes.size step 2) {
            sink.ascii(" ${attributes[i]}=\"")
            sink.escaped(attributes[i + 1])
            sink.ascii("\"")
        }
        if (children.isEmpty()) return sink.ascii("/>\n")
        sink.ascii(">\n")
        for (child in children) child.write(sink, depth + 1, measure)
        sink.indent(depth)
        sink.ascii("</$name>\n")
    }
}

/** The corners of a [line] one after the other, and the first again where it is closed. They are only written out in the file. */
internal class IpcPath(private val line: Polyline) : IpcNode("PolyBegin") {
    override fun write(sink: ByteSink, depth: Int, measure: IpcMeasure) {
        for (i in line.indices) corner(sink, depth, line[i], if (i == 0) "PolyBegin" else "PolyStepSegment", measure)
        if (line.isClosed) corner(sink, depth, line[0], "PolyStepSegment", measure)
    }

    private fun corner(sink: ByteSink, depth: Int, at: Point, name: String, measure: IpcMeasure) {
        sink.indent(depth)
        sink.ascii("<$name x=\"${measure.length(at.x)}\" y=\"${measure.length(-at.y)}\"/>\n")
    }
}

/** The whole file with [root] in it. */
internal fun document(root: IpcNode, measure: IpcMeasure): ByteArray {
    val sink = ByteSink()
    sink.ascii("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    root.write(sink, 0, measure)
    return sink.toByteArray()
}

private fun ByteSink.indent(depth: Int) = repeat(depth * 2) { byte(' '.code) }

private fun ByteSink.escaped(text: String) {
    if (text.all { it in ' '..'~' && it !in "<>&\"" }) return ascii(text)
    val safe = buildString {
        for (c in text.withoutControls()) {
            when (c) {
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '&' -> append("&amp;")
                '"' -> append("&quot;")
                '\t' -> append("&#x9;")
                '\n' -> append("&#xA;")
                '\r' -> append("&#xD;")
                else -> append(c)
            }
        }
    }
    bytes(safe.encodeToByteArray())
}

/** The text without the characters that no XML file can hold. */
internal fun String.withoutControls(): String = filterNot { (it < ' ' && it !in "\t\n\r") || it == '\uFFFE' || it == '\uFFFF' }
