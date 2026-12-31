package dittotrace.simulation

import dittotrace.simulation.SpiceScanner.Companion.NONE

/** The names of parameters with their values, as SPICE's text has them. */
internal typealias SpicePairs = List<Pair<String, String>>

/** What a library's text defines, each with the [code] that defines it. */
internal sealed class SpiceUnit(val name: String, val code: String) {
    /** A `.model` line of the type [type] with its parameters. */
    class Device(name: String, code: String, val type: String, val parameters: SpicePairs) : SpiceUnit(name, code)

    /** A `.model` line that takes the model [parent] and changes some of its parameters. */
    class KindOf(name: String, code: String, val parent: String, val parameters: SpicePairs) : SpiceUnit(name, code)

    /** A line of several coupled conductors, which only the simulator understands. */
    class CoupledLine(name: String, code: String) : SpiceUnit(name, code)

    class Subcircuit(name: String, code: String, val pins: List<String>, val parameters: SpicePairs) : SpiceUnit(name, code)

    /** The file at the path [name] stands here. */
    class Include(name: String) : SpiceUnit(name, "")
}

/** Reads the definitions out of SPICE source and passes over everything else. */
internal class SpiceReader(text: String) {
    private val scan = SpiceScanner(text)
    private val text = scan.text

    /** Where the last run of comments ends that was found to stand before no definition. */
    private var plainCommentsEnd = 0

    fun read(): List<SpiceUnit> {
        val units = mutableListOf<SpiceUnit>()
        var at = 0
        while (!scan.isEnd(at)) at = unit(at, units)
        return units
    }

    /** Passes over the definition or line at [at], and adds it to [units] if a library can offer it. */
    private fun unit(at: Int, units: MutableList<SpiceUnit>?): Int {
        var end = definition(at, units)
        if (end == NONE) end = control(at)
        if (end == NONE) end = include(at, units)
        if (end == NONE) end = scan.lineEnd(at)
        if (end == NONE) end = scan.comment(at)
        return if (end == NONE) scan.pastNewline(at + 1) else end
    }

    private fun definition(start: Int, units: MutableList<SpiceUnit>?): Int {
        var at = start
        var next = scan.commentLine(at)
        if (next != NONE && at < plainCommentsEnd) return NONE
        while (next != NONE) {
            at = next
            next = scan.commentLine(at)
        }
        val word = scan.pastSeparator(at)
        val end =
            when {
                scan.startsWith(MODEL, word) -> model(start, word + MODEL.length, units)
                scan.startsWith(SUBCIRCUIT, word) -> subcircuit(start, word + SUBCIRCUIT.length, units)
                else -> NONE
            }
        if (end == NONE) plainCommentsEnd = at
        return end
    }

    private fun model(start: Int, from: Int, units: MutableList<SpiceUnit>?): Int {
        val nameStart = separator(from)
        val nameEnd = word(nameStart, "a model's name")
        val name = text.substring(nameStart, nameEnd)
        val typeStart = separator(nameEnd)
        val parameters = mutableListOf<Pair<String, String>>()
        if (scan.startsWith(KIND_OF, typeStart)) {
            val parentStart = scan.pastSeparator(typeStart + KIND_OF.length)
            val parentEnd = word(parentStart, "a model's name")
            val ownType = scan.separator(parentEnd).let { if (it == NONE) NONE else scan.modelType(it) }
            val end = lineEnd(pairs(if (ownType == NONE) parentEnd else ownType, parameters))
            units?.add(SpiceUnit.KindOf(name, text.substring(start, end), text.substring(parentStart, parentEnd), parameters))
            return end
        }
        val coupledEnd = typeStart + COUPLED.length
        if (scan.startsWith(COUPLED, typeStart) && scan.word(typeStart) == coupledEnd) {
            val end = scan.pastNewline(coupledEnd)
            units?.add(SpiceUnit.CoupledLine(name, text.substring(start, end)))
            return end
        }
        val typeEnd = scan.modelType(typeStart)
        if (typeEnd == NONE) problem(typeStart, "a model's type")
        val end = lineEnd(pairs(typeEnd, parameters))
        units?.add(SpiceUnit.Device(name, text.substring(start, end), text.substring(typeStart, typeEnd), parameters))
        return end
    }

    /** Reads `name=value` pairs after [from] into [into], and says where they end. */
    private fun pairs(from: Int, into: MutableList<Pair<String, String>>): Int {
        var at = from
        while (true) {
            val nameStart = scan.separator(at)
            if (nameStart == NONE) return at
            val nameEnd = scan.name(nameStart)
            if (nameEnd == NONE) return at
            val valueStart = scan.separator(nameEnd)
            if (valueStart == NONE) return at
            at = scan.value(valueStart)
            into += text.substring(nameStart, nameEnd) to text.substring(valueStart, at)
        }
    }

    private fun subcircuit(start: Int, from: Int, units: MutableList<SpiceUnit>?): Int {
        val nameStart = separator(from)
        val nameEnd = word(nameStart, "a model's name")
        val pins = mutableListOf<String>()
        val parameters = mutableListOf<Pair<String, String>>()
        var at = nameEnd
        while (true) {
            val pinStart = scan.separator(at)
            if (pinStart == NONE || subcircuitPairs(pinStart, null) != NONE) break
            val pinEnd = scan.pinName(pinStart)
            if (pinEnd == NONE) break
            pins += text.substring(pinStart, pinEnd)
            at = pinEnd
        }
        val pairs = subcircuitPairs(scan.separator(at).let { if (it == NONE) at else it }, parameters)
        if (pairs != NONE) at = pairs
        at = lineEnd(at)
        while (true) {
            val last = scan.pastSeparator(at)
            if (scan.startsWith(END, last)) {
                val end = scan.pastNewline(last + END.length)
                units?.add(SpiceUnit.Subcircuit(text.substring(nameStart, nameEnd), text.substring(start, end), pins, parameters))
                return end
            }
            if (scan.isEnd(at)) problem(at, "an .ends line")
            at = unit(at, null)
        }
    }

    /** Where the parameters of a subcircuit that start at [from] end; [NONE] where none do. */
    private fun subcircuitPairs(from: Int, into: MutableList<Pair<String, String>>?): Int {
        var at = from
        if (scan.startsWith(PARAMETERS, at)) {
            at += PARAMETERS.length
        } else {
            val line = scan.newline(at)
            if (line != NONE && scan.startsWith(PARAMETER_LINE, line)) at = line + PARAMETER_LINE.length
        }
        at = scan.pastSeparator(at)
        var end = NONE
        while (at != NONE) {
            if (scan.comment(at) != NONE) break
            val nameEnd = scan.name(at)
            val valueStart = if (nameEnd == NONE) NONE else scan.equalsSign(nameEnd)
            if (valueStart == NONE) break
            end = scan.value(valueStart)
            into?.add(text.substring(at, nameEnd) to text.substring(valueStart, end))
            at = scan.separator(end)
        }
        return end
    }

    private fun control(at: Int): Int {
        val word = scan.pastSeparator(at)
        if (!scan.startsWith(CONTROL, word)) return NONE
        val end = text.indexOf(CONTROL_END, word, ignoreCase = true)
        return if (end < 0) NONE else scan.pastNewline(end + CONTROL_END.length)
    }

    private fun include(at: Int, units: MutableList<SpiceUnit>?): Int {
        val word = scan.pastSeparator(at)
        if (!scan.startsWith(INCLUDE, word)) return NONE
        val wordEnd = scan.word(word + INCLUDE.length).let { if (it == NONE) word + INCLUDE.length else it }
        val path = scan.separator(wordEnd)
        return if (path == NONE || scan.isEnd(path)) NONE else includedPath(path, units)
    }

    private fun includedPath(path: Int, units: MutableList<SpiceUnit>?): Int {
        val quote = text[path]
        val closing = if (quote == '"' || quote == '\'') text.indexOf(quote, path + 1) else -1
        if (closing >= 0) {
            val end = scan.newline(scan.pastSeparator(closing + 1))
            if (end != NONE) {
                units?.add(SpiceUnit.Include(text.substring(path + 1, closing)))
                return end
            }
        }
        var pathEnd = path
        while (scan.newline(pathEnd) == NONE) pathEnd++
        units?.add(SpiceUnit.Include(text.substring(path, pathEnd)))
        return scan.newline(pathEnd)
    }

    private fun separator(at: Int): Int = scan.separator(at).also { if (it == NONE) problem(at, "a space") }

    private fun word(at: Int, what: String): Int = scan.word(at).also { if (it == NONE) problem(at, what) }

    private fun lineEnd(at: Int): Int {
        val end = scan.newline(at).let { if (it == NONE) scan.newline(scan.pastSeparator(at)) else it }
        if (end == NONE) problem(at, "the end of the line")
        return end
    }

    private fun problem(at: Int, wanted: String): Nothing = throw SpiceSyntaxProblem(at, "expected $wanted")

    private companion object {
        const val MODEL = ".model"
        const val KIND_OF = "ako:"
        const val COUPLED = "CPL"
        const val SUBCIRCUIT = ".subckt"
        const val END = ".ends"
        const val PARAMETERS = "params:"
        const val PARAMETER_LINE = ".param"
        const val CONTROL = ".control"
        const val CONTROL_END = ".endc"
        const val INCLUDE = ".inc"
    }
}
