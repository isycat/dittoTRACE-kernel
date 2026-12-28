package dittotrace.project

import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.only
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.checks.Check
import dittotrace.schematic.checks.Exclusion
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.id

internal const val ACCEPTED = "accepted"

/** What a fault is called, which two checks share where they differ only in how bad the fault is. */
private val Check.word: String get() = if (Check.entries.last { it.key == key } ==
    this
) {
    key.replace('_', ' ')
} else {
    name.lowercase().replace('_', ' ')
}
private val CHECKS = Check.entries.associateBy { it.word }

/** Writes the faults of the schematic that are [accepted]. */
internal fun YamlWriter.accepted(accepted: List<Exclusion>) {
    val order = compareBy<Exclusion>({ it.check.word }, { it.sheet?.toString().orEmpty() }, { it.at.y }, { it.at.x })
        .thenBy { it.items.joinToString() }.thenBy { it.childText }.thenBy { it.comment }
    list(ACCEPTED, accepted.sortedWith(order)) { fault ->
        item {
            text("fault", fault.check.word)
            line("at") { point(fault.at) }
            list("items", fault.items) { textItem(it.toString()) }
            fault.sheet?.let { text("on", it.toString()) }
            list("items on", fault.itemSheets) { textItem(it.toString()) }
            if (fault.childText.isNotEmpty()) text("text", fault.childText)
            if (fault.comment.isNotEmpty()) text("note", fault.comment)
        }
    }
}

/** Reads a path of ids, as `/19f4cebc-…/77d2…`. */
internal fun YamlNode.idPath(): UuidPath = UuidPath(
    text().split('/').filter {
        it.isNotEmpty()
    }.map { Uuid.parse(it) ?: fail("'$it' is no id") }.ifEmpty { fail("There should be a path of ids") },
)

internal fun YamlNode.accepted(): List<Exclusion> = list { node ->
    val entries = Entries(node)
    Exclusion(
        entries.need("fault").let { CHECKS[it.text()] ?: it.fail("Nothing is checked for '${it.text()}'") },
        entries.need("at").only { point() },
        entries.take("items")?.list { it.only { id() } }.orEmpty(),
        entries.take("on")?.let { it.idPath() },
        entries.take("items on")?.list { it.idPath() }.orEmpty(),
        entries.text("text"),
        entries.text("note"),
    ).also { entries.finish() }
}
