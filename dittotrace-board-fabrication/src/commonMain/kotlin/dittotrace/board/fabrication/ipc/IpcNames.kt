package dittotrace.board.fabrication.ipc

import dittotrace.geometry.Point
import dittotrace.syntax.formatPlaces

/** Gives everything in the file a name that nothing else has, made of the one it has on the board. */
internal class IpcNames(private val isRevisionB: Boolean) {
    private val given = HashMap<Pair<String, String>, String>()
    private val taken = HashMap<String, HashSet<String>>()

    /** The name of what the board calls [text]. Things of another [kind] with the same text get another name. */
    fun of(text: String, kind: String = ""): String = given.getOrPut(kind to text) {
        // References and part numbers are only looked up among their own kind.
        val others = taken.getOrPut(if (kind == COMPONENT || kind == PART) kind else "") { HashSet() }
        val name = legal(text)
        generateSequence(1) { it + 1 }.map { "${name}_$it" }.let { sequenceOf(name) + it }.first(others::add)
    }

    /** The [text] without what the format does not allow in names. */
    fun legal(text: String): String =
        if (isRevisionB) text.map { if (it in LETTERS) it else '_' }.joinToString("") else text.withoutControls().replace(':', '_')

    companion object {
        const val COMPONENT = "CMP"
        const val PART = "REF"
        private val LETTERS = (('a'..'z') + ('A'..'Z') + ('0'..'9') + "_\\-.+><".toList()).toSet()
    }
}

/** Writes lengths in the unit of the file. */
internal class IpcMeasure(isMetric: Boolean, private val decimals: Int) {
    val unit: String = if (isMetric) "MILLIMETER" else "INCH"

    /** The unit as properties name it. */
    val shortUnit: String = if (isMetric) "MM" else "INCH"
    private val scale = if (isMetric) 1 / NANOMETRES else 1 / MILLIMETRES_PER_INCH / NANOMETRES

    fun length(value: Int): String = number(scale * value)

    /** The [value] without zeros at its end but for one. */
    fun number(value: Double, places: Int = decimals): String {
        var text = formatPlaces(value, places)
        val point = text.indexOf('.')
        if (point >= 0) {
            var end = text.length
            while (end - point > 2 && text[end - 1] == '0' && text[end - 2] == '0') end--
            text = text.substring(0, end)
        }
        return if (text.startsWith('-') && text.all { it in "-0." }) text.substring(1) else text
    }

    private companion object {
        const val NANOMETRES = 1e6
        const val MILLIMETRES_PER_INCH = 25.4
    }
}

/** Says that this is at [p], whose parts are called [x] and [y]. */
internal fun IpcNode.at(p: Point, measure: IpcMeasure, x: String = "x", y: String = "y"): IpcNode =
    set(x, measure.length(p.x)).set(y, measure.length(-p.y))
