package dittotrace.schematic.simulation

/**
 * How the nets of a part are written for a code model of XSPICE, as the field `Sim.NodesFormat` says. In `%vd[? ?] ~?` each
 * `?` stands for a net, `%` starts the kind of port, brackets hold a vector and `~` inverts a digital port.
 */
internal class NodePattern private constructor(private val parts: List<String>) {
    /** The [nets] as they are written; null where there are more or fewer of them than the pattern has places for. */
    fun fill(nets: List<String>): List<String>? =
        if (nets.size == parts.size) parts.zip(nets) { part, net -> part.replaceFirst("?", " $net ") } else null

    companion object {
        /** Reads [text]; null where it is not a pattern. */
        fun parse(text: String): NodePattern? = Reader(text).read()

        private val PORT = Regex("%[ \\t()]*((?:[vigh]d)|(?:vnam)|[vighd])", RegexOption.IGNORE_CASE)
    }

    private class Reader(private val text: String) {
        private val parts = mutableListOf<String>()
        private val open = StringBuilder()
        private var isInVector = false

        /** How many nets the last kind of port still needs before anything else may come. */
        private var needed = 0
        private var isInverted = false

        fun read(): NodePattern? {
            var at = 0
            while (at < text.length) {
                val length = when (text[at]) {
                    ' ', '\t', '\n', '\r', '\u000b', '\u000c', '(', ')' -> 1
                    '?' -> net()
                    '[' -> openVector()
                    ']' -> closeVector()
                    '~' -> invert()
                    '%' -> port(at)
                    else -> 0
                }
                if (length == 0) return null
                at += length
            }
            val isUnfinished = open.isNotEmpty() || isInVector || needed > 0
            return if (parts.isEmpty() || isUnfinished) null else NodePattern(parts)
        }

        private fun net(): Int {
            parts += open.append('?').toString()
            open.clear()
            isInverted = false
            needed = maxOf(0, needed - 1)
            return 1
        }

        private fun openVector(): Int {
            if (isInVector || isInverted) return 0
            isInVector = true
            needed = 0
            open.append('[')
            return 1
        }

        private fun closeVector(): Int {
            if (!isInVector || open.isNotEmpty() || needed > 0) return 0
            isInVector = false
            parts[parts.lastIndex] += "]"
            return 1
        }

        private fun invert(): Int {
            if (isInverted) return 0
            isInverted = true
            open.append('~')
            return 1
        }

        private fun port(at: Int): Int {
            val port = PORT.matchAt(text, at) ?: return 0
            if (isInverted) return 0
            needed = if (port.groupValues[1].length == 2) 2 else 1
            open.append(port.value)
            return port.value.length
        }
    }
}
