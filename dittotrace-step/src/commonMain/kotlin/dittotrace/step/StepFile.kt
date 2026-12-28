package dittotrace.step

import dittotrace.syntax.parseDouble

/** Says why a file can't be read as a STEP file. */
class StepError(message: String) : Exception(message)

/** A STEP file taken apart into its entities, each of which stays as it is written. */
class StepFile private constructor(private val entities: List<Entity>) {
    /** The entity with this [id], whose text is in [data] [from] one place [to] another. */
    private class Entity(val id: Int, val data: ByteArray, val from: Int, val to: Int) {
        constructor(id: Int, text: String) : this(id, text.encodeToByteArray(), 0, text.length)

        fun isA(kind: String): Boolean {
            val end = from + kind.length
            if (end >= to) return false
            for (i in kind.indices) if (letter(from + i).uppercaseChar() != kind[i]) return false
            return letter(end) == '(' || letter(end).isWhitespace()
        }

        private fun letter(at: Int) = data[at].toInt().toChar()

        override fun toString(): String = ByteText().also { it.copy(data, from, to) { id -> id } }.toString()
    }

    private val byId = HashMap<Int, Entity>(entities.size * 2).also { map -> entities.associateByTo(map) { it.id } }

    internal val size: Int get() = entities.size

    /** The text of the entity [id] on one line. */
    internal fun text(id: Int): String = (byId[id] ?: throw StepError("There is no entity #$id")).toString()

    /** The numbers of all entities of one [kind], as `PRODUCT`. */
    internal fun all(kind: String): List<Int> = entities.filter { it.isA(kind) }.map { it.id }

    /** The texts of the entities that have several kinds at once, and are such that [isWanted]. */
    internal fun mixed(isWanted: (String) -> Boolean): List<String> =
        entities.filter { it.data[it.from] == BRACKET }.map { it.toString() }.filter(isWanted)

    internal fun isA(id: Int, kind: String): Boolean = byId[id]?.isA(kind) == true

    /** What stands between the brackets of the entity [id], one text for each value. */
    internal fun values(id: Int): List<String> = splitValues(text(id).substringAfter('(').substringBeforeLast(')'))

    /**
     * The two opposite corners of the box around all corners of its bodies, in the unit of the file. It leaves out what bulges past the
     * corners, and how an assembly moves its parts. Null where there are no corners.
     */
    fun box(): Pair<Place, Place>? {
        val corners = all("VERTEX_POINT").mapNotNull { id ->
            val point = values(id).lastOrNull()?.trim()?.removePrefix("#")?.toIntOrNull()?.takeIf { isA(it, "CARTESIAN_POINT") }
            val at = point?.let { splitValues(values(it).last().trim().removeSurrounding("(", ")")).mapNotNull(::parseDouble) }
            at?.takeIf { it.size == AXES }?.let { (x, y, z) -> Place(x, y, z) }
        }
        if (corners.isEmpty()) return null
        return Place(corners.minOf { it.x }, corners.minOf { it.y }, corners.minOf { it.z }) to
            Place(corners.maxOf { it.x }, corners.maxOf { it.y }, corners.maxOf { it.z })
    }

    /** This with other texts for some entities, and with new ones for numbers that are not there yet. */
    internal fun with(texts: Map<Int, String>): StepFile = StepFile(
        entities.map { entity -> texts[entity.id]?.let { Entity(entity.id, it) } ?: entity } +
            texts.filter { it.key !in byId }.map { (id, text) -> Entity(id, text) },
    )

    internal val lastId: Int get() = entities.maxOf { it.id }

    /** Puts all entities into [out] with the numbers from [first] on. Says what each number became. */
    internal fun copyTo(out: ByteText, first: Int): (Int) -> Int {
        val numbers = HashMap<Int, Int>(entities.size * 2)
        entities.forEachIndexed { i, entity -> numbers[entity.id] = first + i }
        val number: (Int) -> Int = { id -> numbers[id] ?: throw StepError("There is no entity #$id") }
        for (entity in entities) {
            out.add("#").add(number(entity.id).toString()).add("=")
            out.copy(entity.data, entity.from, entity.to, number)
            out.add(";\n")
        }
        return number
    }

    companion object {
        private const val AXES = 3

        /** Reads [data]. Throws a [StepError] if it is not a STEP file. */
        fun read(data: ByteArray): StepFile {
            val entities = ArrayList<Entity>()
            var isData = false
            var isWhole = false
            val statements = Statements(data)
            if (!statements.next() || statements.word() != "ISO-10303-21") throw StepError("This is not a STEP file")
            while (statements.next()) {
                val word = statements.word()
                when {
                    isData && word.startsWith('#') -> entities += statements.entity() ?: continue
                    word.startsWith("DATA") -> isData = true
                    word.startsWith("ENDSEC") -> {
                        isWhole = isData
                        isData = false
                    }
                }
            }
            if (!isWhole || entities.isEmpty()) throw StepError("The STEP file is cut off or has no content")
            return StepFile(entities)
        }
    }

    /** Goes through a file from one semicolon to the next. */
    private class Statements(private val data: ByteArray) {
        private var start = 0
        private var end = -1

        fun next(): Boolean {
            start = skipBlanks(data, end + 1)
            end = start
            while (end < data.size && data[end] != END) end = skipped(data, end)
            return end < data.size
        }

        /** What the statement starts with. */
        fun word(): String = data.decodeToString(start, minOf(end, start + LONGEST_WORD)).trimEnd()

        fun entity(): Entity? {
            var at = start + 1
            var id = 0
            while (at < end && data[at] in DIGITS) id = id * TEN + (data[at++] - ZERO)
            at = skipBlanks(data, at)
            if (at >= end || data[at] != EQUALS) return null
            at = skipBlanks(data, at + 1)
            var last = end
            while (last > at && data[last - 1] <= BLANK) last--
            return Entity(id, data, at, last)
        }

        private companion object {
            const val END = ';'.code.toByte()
            const val EQUALS = '='.code.toByte()
            const val LONGEST_WORD = 12
        }
    }
}

private const val BRACKET = '('.code.toByte()
internal const val BLANK = ' '.code.toByte()
internal const val TEN = 10
internal const val ZERO = '0'.code.toByte()
internal val DIGITS = '0'.code.toByte()..'9'.code.toByte()
private const val QUOTE = '\''.code.toByte()
private const val SLASH = '/'.code.toByte()
private const val STAR = '*'.code.toByte()

/** Where the text goes on after what is at [at]: after a whole text in quotes, a whole comment, or one letter. */
internal fun skipped(data: ByteArray, at: Int): Int {
    if (data[at] == QUOTE) {
        var end = at + 1
        while (end < data.size && data[end] != QUOTE) end++
        return end + 1
    }
    return if (isComment(data, at)) commentEnd(data, at) else at + 1
}

internal fun isComment(data: ByteArray, at: Int): Boolean = data[at] == SLASH && at + 1 < data.size && data[at + 1] == STAR

private fun commentEnd(data: ByteArray, at: Int): Int {
    var end = at + 2
    while (end + 1 < data.size && (data[end] != STAR || data[end + 1] != SLASH)) end++
    return end + 2
}

private fun skipBlanks(data: ByteArray, from: Int): Int {
    var at = from
    while (at < data.size) {
        at = if (data[at] in 0..BLANK) {
            at + 1
        } else if (isComment(data, at)) {
            commentEnd(data, at)
        } else {
            return at
        }
    }
    return at
}

/** The values in [text] that have commas between them outside of quotes and brackets. */
internal fun splitValues(text: String): List<String> {
    val values = ArrayList<String>()
    var depth = 0
    var isQuoted = false
    var from = 0
    text.forEachIndexed { i, c ->
        when {
            c == '\'' -> isQuoted = !isQuoted
            isQuoted -> Unit
            c == '(' -> depth++
            c == ')' -> depth--
            c == ',' && depth == 0 -> {
                values += text.substring(from, i).trim()
                from = i + 1
            }
        }
    }
    return values + text.substring(from).trim()
}
