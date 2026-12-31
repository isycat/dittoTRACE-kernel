package dittotrace.drawing.format

import dittotrace.yaml.LineForm
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineValues
import dittotrace.yaml.LineWriter
import dittotrace.yaml.ValueKind
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.read
import dittotrace.yaml.write

/** The key of the line of an item that has more to say than fits in it. */
const val LINE = "line"
const val NOTES = "notes"

/** An item of a list that is one line, or where [more] has something to write that line and the entries below it. */
fun YamlWriter.lineItem(hasMore: Boolean, write: LineWriter.() -> Unit, more: YamlWriter.() -> Unit) {
    if (!hasMore) return lineItem(write)
    item {
        line(LINE, write)
        more()
    }
}

/** Gives [read] the line of an item, and [more] each other entry where it has some. */
inline fun <T> YamlNode.lined(
    more: (key: String, node: YamlNode) -> Unit = { key, node -> node.unknown(key) },
    read: (LineReader) -> T,
): T {
    if (!hasEntries) return read(line())
    var line: YamlNode? = null
    val others = ArrayList<Pair<String, YamlNode>>()
    entries { key, node -> if (key == LINE) line = node else others += key to node }
    for ((key, node) in others) more(key, node)
    return read((line ?: fail("There should be a '$LINE:' here")).line())
}

/** What the line of this node says in the words of [values], which must be all that it says. */
fun YamlNode.values(values: LineValues): LineValues {
    val line = line()
    line.read(values)
    line.finish()
    return values
}

/** Writes what users noted on an item. */
fun YamlWriter.notes(notes: Map<String, String>) = section(NOTES) {
    for (key in notes.keys.sorted()) text(key, notes.getValue(key))
}

fun YamlNode.notes(): Map<String, String> = map { it.text() }

/** The one thing that [read] reads from the line of this node. */
inline fun <T> YamlNode.only(read: LineReader.() -> T): T {
    val line = line()
    return line.read().also { line.finish() }
}

/** Writes the line that [values] say, where they say anything. */
fun YamlWriter.written(key: String, values: LineValues) {
    if (!values.isEmpty) line(key) { write(values) }
}

val YES_NO: ValueKind<Boolean> = ValueKind.choice(mapOf("yes" to true, "no" to false))

/** A form that lets parts of forms, which several share, add their words. */
open class Words(start: String = "", isRun: Boolean = false) : LineForm(start, isRun) {
    fun flag(word: String) = word(word)

    fun number(word: String) = word(word, ValueKind.NUMBER)

    fun length(word: String) = word(word, ValueKind.LENGTH)
}

/** The entries of a [node], of which each is taken once. */
class Entries(private val node: YamlNode) {
    private val left = LinkedHashMap<String, YamlNode>().also { all -> node.entries { key, entry -> all[key] = entry } }

    operator fun contains(key: String): Boolean = key in left

    /** What stands at [key]; null where that is not there. */
    fun take(key: String): YamlNode? = left.remove(key)

    /** What stands at [key], which has to be there. */
    fun need(key: String): YamlNode = take(key) ?: node.fail("There should be a '$key:' here")

    fun text(key: String): String = take(key)?.text().orEmpty()

    fun flag(key: String): Boolean = take(key)?.flag() == true

    fun notes(): Map<String, String> = take(NOTES)?.notes().orEmpty()

    /** Reads what stands at [key] into [values], or clears them where nothing does. */
    fun values(key: String, values: LineValues): LineValues = take(key)?.values(values) ?: values.clear()

    /** Stops where something was not taken, as it is not understood. */
    fun finish() {
        for ((key, entry) in left) entry.unknown(key)
    }
}
