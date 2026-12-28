package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Exclusion
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.ItemName
import dittotrace.drawing.format.Words
import dittotrace.drawing.format.values
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.settings.format.BoardSettingsFormat
import dittotrace.settings.format.CheckNames
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.write

internal const val ACCEPTED = "accepted"
private const val FAULT = "fault"
private const val PLACE = "at"
private const val ITEMS = "items"
private const val NOTE = "note"

/** The references of the parts that a fault is about. They are for people, as what counts is [ITEMS]. */
private const val ABOUT = "about"

private fun word(severity: Severity) = when (severity) {
    Severity.IGNORED -> "ignore"
    Severity.WARNING -> "warning"
    else -> "error"
}

/** The settings of boards, with the checks that boards have. */
internal val SETTINGS = BoardSettingsFormat(
    CheckNames(
        BoardCheck.entries.associate { it.key to word(it.usual) },
        mapOf("text_thickness" to BoardCheck.LINE_WIDTH.key, "hole_near_hole" to BoardCheck.HOLE_TO_HOLE.key),
    ),
)

/** `102.5,80 on F.Cu`: where a fault is. */
private object FaultPlace : Words() {
    val at = first("place", ValueKind.PLACE)
    val layer = word("on", ValueKind.LAYER)
}

private val BoardCheck.word: String get() = key.replace('_', ' ')
private val CHECKS = BoardCheck.entries.associateBy { it.word }

/** Writes the faults of the [board] that are [accepted], with its items as [names] has them. */
internal fun YamlWriter.accepted(accepted: List<Exclusion>, board: Board, names: ItemNames) {
    if (accepted.isEmpty()) return
    val parts = board.all<Footprint>().associateBy { it.id }

    fun reference(id: Uuid): String? = parts[names.nameOf(id).let { it.part ?: it.id }]?.reference?.ifEmpty { null }
    val order = compareBy<Exclusion>({ it.check.key }, { it.at.y }, { it.at.x }, { it.layer })
        .thenBy { fault -> fault.items.joinToString { names.nameOf(it).toString() } }.thenBy { it.comment }
    list(ACCEPTED, accepted.sortedWith(order)) { fault ->
        item {
            text(FAULT, fault.check.word)
            val place = LineValues(FaultPlace)
            place[FaultPlace.at] = fault.at
            place.say(FaultPlace.layer, fault.layer, Layer.UNDEFINED)
            line(PLACE) { write(place) }
            list(ITEMS, fault.items) { textItem(names.nameOf(it).toString()) }
            texts(ABOUT, fault.items.mapNotNull(::reference).distinct())
            if (fault.comment.isNotEmpty()) text(NOTE, fault.comment)
        }
    }
}

internal fun YamlNode.accepted(items: NamedItems): List<Exclusion> = list { node ->
    val entries = Entries(node)
    val check = entries.need(FAULT).let { CHECKS[it.text()] ?: it.fail("Nothing is checked for '${it.text()}'") }
    val place = entries.need(PLACE).values(LineValues(FaultPlace))
    val about = entries.take(ITEMS)?.list { ItemName.parse(it.text()) ?: it.fail("'${it.text()}' is no id of an item") }.orEmpty()
    entries.take(ABOUT)
    val layer = place[FaultPlace.layer] ?: Layer.UNDEFINED
    Exclusion(check, checkNotNull(place[FaultPlace.at]), about.map(items::idOf), layer, entries.text(NOTE)).also { entries.finish() }
}
