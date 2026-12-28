package dittotrace.board.format

import dittotrace.board.Nets
import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.NOTES
import dittotrace.drawing.format.holes
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.only
import dittotrace.drawing.format.outline
import dittotrace.drawing.format.values
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineReader
import dittotrace.yaml.YamlNode
import dittotrace.yaml.id

/** Reads the areas of a board. */
internal class AreaReader(private val nets: Nets.Editor, private val ids: GivenIds) {
    private val lines = AreaLines()

    fun read(node: YamlNode): List<Zone> = node.list { Area(it).read() }

    private inner class Area(private val node: YamlNode) {
        private var isRule = false
        private var id: Uuid? = null
        private var net = Nets.NONE
        private var name = ""
        private var layers = LayerSet.NONE
        private var priority = 0
        private var teardrop: Zone.Teardrop? = null
        private var rule = RuleArea(forbidsTracks = false, forbidsVias = false, forbidsPads = false)
        private var outline: Polyline? = null
        private var holes = emptyList<Polyline>()
        private var starts = emptyMap<Layer, Point>()
        private var isLocked = false
        private var notes = emptyMap<String, String>()

        fun read(): Zone {
            lines.clear()
            node.entries { key, entry -> if (!headPart(key, entry) && !rulePart(key, entry) && !fillPart(key, entry)) entry.unknown(key) }
            val outline = outline?.let { Polygon((listOf(it) + holes).toMutableList()) }
            return Zone(
                ids.unique(id ?: idOf(outline)),
                outline,
                layers,
                net,
                name,
                priority,
                lines.style(),
                rule.takeIf { isRule },
                teardrop,
                starts,
                isLocked = isLocked,
                properties = notes,
            )
        }

        private fun idOf(outline: Polygon?): Uuid {
            val mixer = IdMixer(IdMixer.Kind.AREA).add(if (net == Nets.NONE) "" else nets[net].name)
            for (layer in layers) mixer.add(layer.id)
            outline?.outline?.let(mixer::add)
            return mixer.id()
        }

        private fun headPart(key: String, entry: YamlNode): Boolean {
            when (key) {
                AREA -> isRule = when (entry.text()) {
                    FILLED -> false
                    RULES -> true
                    else -> entry.fail("An area is either '$FILLED' or '$RULES'")
                }
                "net" -> net = nets.named(entry.text())
                "name" -> name = entry.text()
                "id" -> id = entry.only { id() }
                "locked" -> isLocked = entry.flag()
                "layers" -> layers = entry.layers()
                "priority" -> priority = entry.only { whole() }.toInt()
                NOTES -> notes = entry.notes()
                else -> return false
            }
            return true
        }

        private fun rulePart(key: String, entry: YamlNode): Boolean {
            when (key) {
                "keeps out" -> rule = entry.keptOut(rule)
                "places parts" -> rule = rule.copy(placesFootprints = entry.flag())
                "parts of sheet" -> rule = rule.copy(source = RuleArea.PlacementSource.Sheet(entry.text()))
                "parts of class" -> rule = rule.copy(source = RuleArea.PlacementSource.ComponentClass(entry.text()))
                "parts of group" -> rule = rule.copy(source = RuleArea.PlacementSource.OfGroup(entry.text()))
                "repeats" -> {
                    entry.values(lines.repeats)
                    rule = rule.copy(repetition = lines.repetition())
                }
                else -> return false
            }
            return true
        }

        private fun fillPart(key: String, entry: YamlNode): Boolean {
            when (key) {
                "teardrop" -> teardrop = TEARDROPS.entries.find { it.value == entry.text() }?.key ?: entry.fail("It is at a pad or a track")
                "fill" -> entry.values(lines.fill)
                "net of lines" -> entry.values(lines.hatch)
                HATCH_STARTS -> starts = readStarts(entry)
                "evened out" -> entry.values(lines.thieving)
                "drawn" -> entry.values(lines.edge)
                "outline" -> outline = entry.outline()
                "holes" -> holes = entry.holes()
                else -> return false
            }
            return true
        }
    }
}

/** Where the lines of an area start on each of its layers. */
private fun readStarts(node: YamlNode): Map<Layer, Point> {
    val starts = LinkedHashMap<Layer, Point>()
    node.entries { key, entry -> starts[LayerWords.find(key) ?: entry.unknown(key)] = entry.only { point() } }
    return starts
}

private fun YamlNode.keptOut(rule: RuleArea): RuleArea {
    var kept = rule
    for (word in texts()) {
        kept = when (word) {
            "tracks" -> kept.copy(forbidsTracks = true)
            "vias" -> kept.copy(forbidsVias = true)
            "pads" -> kept.copy(forbidsPads = true)
            "fills" -> kept.copy(forbidsFills = true)
            "parts" -> kept.copy(forbidsFootprints = true)
            else -> fail("'$word' is nothing that an area can keep out. That can be ${KEPT_OUT.joinToString { it.first }}")
        }
    }
    return kept
}

internal fun YamlNode.layers(): LayerSet =
    texts().fold(LayerSet.NONE) { set, word -> set + (LayerWords.find(word) ?: fail("'$word' is no layer")) }
