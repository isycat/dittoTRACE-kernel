package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.Nets
import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.outlines
import dittotrace.drawing.format.written
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.stackOrder
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.write

internal const val AREA = "area"
internal const val FILLED = "filled"
internal const val RULES = "rules"
internal const val HATCH_STARTS = "lines start"

/** What an area can keep out, by the words for it. */
internal val KEPT_OUT = listOf<Pair<String, (RuleArea) -> Boolean>>(
    "tracks" to { it.forbidsTracks },
    "vias" to { it.forbidsVias },
    "pads" to { it.forbidsPads },
    "fills" to { it.forbidsFills },
    "parts" to { it.forbidsFootprints },
)

/** Writes the areas of a board, without the copper they are filled with. */
internal class AreaWriter(private val board: Board, private val named: Set<Uuid>, val areas: List<Zone> = board.ownAreas()) {
    private val lines = AreaLines()

    fun write(writer: YamlWriter) = writer.list("areas", areas) { item { area(it) } }

    private fun YamlWriter.area(area: Zone) {
        val rule = area.rule
        text(AREA, if (rule == null) FILLED else RULES)
        if (area.net != Nets.NONE) text("net", board.nets.name(area.net))
        // KiCad gives all teardrops the same names, and no longer writes them.
        if (area.name.isNotEmpty() && area.teardrop == null) text("name", area.name)
        if (area.id in named) line("id") { id(area.id) }
        if (area.isLocked) flag("locked", true)
        texts("layers", wordsOf((area.layers and board.layers.enabled).ifNone(area.layers)))
        if (area.priority != 0) line("priority") { whole(area.priority.toLong()) }
        area.teardrop?.let { text("teardrop", TEARDROPS.getValue(it)) }
        if (rule != null) rule(rule)
        lines.set(area.style)
        written("fill", lines.fill)
        written("net of lines", lines.hatch)
        section(HATCH_STARTS) {
            for (layer in area.hatchOffsets.keys.sorted()) line(LayerWords.of(layer)) { point(area.hatchOffsets.getValue(layer)) }
        }
        written("evened out", lines.thieving)
        written("drawn", lines.edge)
        area.outline?.let { outlines(it) }
        notes(area.properties)
    }

    private fun YamlWriter.rule(rule: RuleArea) {
        texts("keeps out", KEPT_OUT.filter { it.second(rule) }.map { it.first })
        if (rule.placesFootprints) flag("places parts", true)
        if (rule.source != RuleArea.PlacementSource.Sheet("")) text(SOURCES.getValue(rule.source::class), rule.source.name)
        rule.repetition?.let {
            lines.set(it)
            line("repeats") { write(lines.repeats) }
        }
    }
}

internal val TEARDROPS = mapOf(Zone.Teardrop.AT_PAD to "pad", Zone.Teardrop.AT_TRACK_END to "track")

private val SOURCES = mapOf(
    RuleArea.PlacementSource.Sheet::class to "parts of sheet",
    RuleArea.PlacementSource.ComponentClass::class to "parts of class",
    RuleArea.PlacementSource.OfGroup::class to "parts of group",
)

/** The areas that people made, in the order of the file. */
private fun Board.ownAreas(): List<Zone> = BoardOrder.areas(this).sorted(all<Zone>().filterNot { it.isMade(this) })

/** Whether the area follows from the rest of the board, as the teardrops of pads that ask for them do. */
internal fun Zone.isMade(board: Board): Boolean = teardrop != null && !board.hasOldTeardrops

internal fun LayerSet.ifNone(other: LayerSet): LayerSet = if (isEmpty()) other else this

internal fun wordsOf(layers: LayerSet): List<String> = layers.stackOrder().map(LayerWords::of)
