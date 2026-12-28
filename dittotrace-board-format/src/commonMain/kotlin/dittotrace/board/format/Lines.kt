package dittotrace.board.format

import dittotrace.yaml.LineForm
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineValues
import dittotrace.yaml.LineWriter
import dittotrace.yaml.ValueKind
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.read

/** Places after the point of lengths on boards, which are counted in nanometres. */
internal const val PLACES = 6

/** The key of the line of an item that has more to say than fits in it. */
internal const val LINE = "line"
internal const val NOTES = "notes"

/** An item of a list that is one line, or where [more] has something to write that line and the entries below it. */
internal fun YamlWriter.lineItem(hasMore: Boolean, write: LineWriter.() -> Unit, more: YamlWriter.() -> Unit) {
    if (!hasMore) return lineItem(write)
    item {
        line(LINE, write)
        more()
    }
}

/** Gives [read] the line of an item, and [more] each other entry where it has some. */
internal inline fun <T> YamlNode.lined(
    more: (key: String, node: YamlNode) -> Unit = { key, node -> node.unknown(key) },
    read: (LineReader) -> T,
): T {
    if (!hasEntries) return read(line(PLACES))
    var line: YamlNode? = null
    val others = ArrayList<Pair<String, YamlNode>>()
    entries { key, node -> if (key == LINE) line = node else others += key to node }
    for ((key, node) in others) more(key, node)
    return read((line ?: fail("There should be a '$LINE:' here")).line(PLACES))
}

/** What the line of this node says in the words of [values], which must be all that it says. */
internal fun YamlNode.values(values: LineValues): LineValues {
    val line = line(PLACES)
    line.read(values)
    line.finish()
    return values
}

/** Writes what users noted on an item. */
internal fun YamlWriter.notes(notes: Map<String, String>) = section(NOTES) {
    for (key in notes.keys.sorted()) text(key, notes.getValue(key))
}

internal fun YamlNode.notes(): Map<String, String> = map { it.text() }

/** What holds of the front and of the back of a hole: `yes` or `no` for both, or one for each with `-` where nothing is said. */
internal val SIDES: ValueKind<Pair<Boolean?, Boolean?>> = run {
    val words = listOf(true to "yes", false to "no", null to "-")
    val all = LinkedHashMap<String, Pair<Boolean?, Boolean?>>()
    for ((value, word) in words) if (value != null) all[word] = value to value
    for ((front, first) in words) for ((back, second) in words) if (front != back) all["$first/$second"] = front to back
    ValueKind.choice(all)
}

internal val YES_NO: ValueKind<Boolean> = ValueKind.choice(mapOf("yes" to true, "no" to false))

/** The words for how joints with tracks are widened. */
internal class TeardropWords(form: Words) {
    private val isOn = form.flag("teardrops")
    private val lengthRatio = form.number("teardrop-length")
    private val longest = form.length("teardrop-longest")
    private val widthRatio = form.number("teardrop-width")
    private val widest = form.length("teardrop-widest")
    private val isCurved = form.flag("teardrop-curved")
    private val filterRatio = form.number("teardrop-filter")
    private val isOnOneTrack = form.flag("teardrop-one-track")
    private val isInZones = form.flag("teardrop-in-areas")

    fun set(values: LineValues, style: dittotrace.board.TeardropStyle) {
        val usual = dittotrace.board.TeardropStyle.DEFAULT
        if (style == usual) return
        values.say(isOn, style.isOn)
        values.say(lengthRatio, style.lengthRatio, usual.lengthRatio)
        values.say(longest, style.longest, usual.longest)
        values.say(widthRatio, style.widthRatio, usual.widthRatio)
        values.say(widest, style.widest, usual.widest)
        values.say(isCurved, style.isCurved)
        values.say(filterRatio, style.filterRatio, usual.filterRatio)
        values.say(isOnOneTrack, !style.spansTwoTracks)
        values.say(isInZones, style.isOnPadsInZones)
    }

    fun get(values: LineValues): dittotrace.board.TeardropStyle {
        val usual = dittotrace.board.TeardropStyle.DEFAULT
        val style = dittotrace.board.TeardropStyle(
            isOn in values,
            values[lengthRatio] ?: usual.lengthRatio,
            values[longest] ?: usual.longest,
            values[widthRatio] ?: usual.widthRatio,
            values[widest] ?: usual.widest,
            isCurved in values,
            values[filterRatio] ?: usual.filterRatio,
            isOnOneTrack !in values,
            isInZones in values,
        )
        return if (style == usual) usual else style
    }
}

/** A form that lets parts of forms, which several share, add their words. */
internal open class Words(start: String = "", isRun: Boolean = false) : LineForm(start, isRun) {
    fun flag(word: String) = word(word)

    fun number(word: String) = word(word, ValueKind.NUMBER)

    fun length(word: String) = word(word, ValueKind.LENGTH)
}
