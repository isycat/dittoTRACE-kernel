package dittotrace.board.format

import dittotrace.board.TeardropStyle
import dittotrace.drawing.format.Words
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** Places after the point of lengths on boards, which are counted in nanometres. */
internal const val PLACES = 6

/** What holds of the front and of the back of a hole: `yes` or `no` for both, or one for each with `-` where nothing is said. */
internal val SIDES: ValueKind<Pair<Boolean?, Boolean?>> = run {
    val words = listOf(true to "yes", false to "no", null to "-")
    val all = LinkedHashMap<String, Pair<Boolean?, Boolean?>>()
    for ((value, word) in words) if (value != null) all[word] = value to value
    for ((front, first) in words) for ((back, second) in words) if (front != back) all["$first/$second"] = front to back
    ValueKind.choice(all)
}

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

    fun set(values: LineValues, style: TeardropStyle) {
        val usual = TeardropStyle.DEFAULT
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

    fun get(values: LineValues): TeardropStyle {
        val usual = TeardropStyle.DEFAULT
        val style = TeardropStyle(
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
