package dittotrace.settings.format

import dittotrace.drawing.format.written
import dittotrace.files.Json
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineWriter
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import kotlin.math.abs
import kotlin.math.roundToInt

/** What is set for one board: its part of a `.kicad_pro` file, which [ownOfBoard] gives, and its [rules] as a `.kicad_dru` file has them. */
class BoardSettings(val settings: Json.Object = Json.Object(emptyMap()), val rules: String? = null)

private const val TRACK_WIDTHS = "track widths"
private const val VIA_SIZES = "via sizes"
private const val PAIR_SIZES = "pair sizes"
private const val WIDTHS = DESIGN + "track_widths"
private const val VIAS = DESIGN + "via_dimensions"
private const val PAIRS = DESIGN + "diff_pair_dimensions"
private const val TEARDROPS = DESIGN + "teardrop_parameters"
private const val SEVERITIES_OF_BOARD = DESIGN + "rule_severities"

/** Writes and reads what is set for a board. The [checks] are those that boards know. */
class BoardSettingsFormat(private val checks: CheckNames) {
    private val classes = ClassLines(ClassSizeTable)

    /** Writes all of [settings] but the faults that are accepted, which are not in it. */
    fun write(yaml: YamlWriter, settings: BoardSettings) {
        val left = SettingsLeft(settings.settings)
        with(yaml) {
            settings("least", LeastTable, left, DESIGN + "rules.")
            trackWidths(left)
            lines(VIA_SIZES, VIA_SIZE, left, VIAS)
            lines(PAIR_SIZES, PAIR_SIZE, left, PAIRS)
            teardrops(left)
            classes.write(this, left)
            tuning(left)
            rules(settings.rules)
            severities("checks", left, SEVERITIES_OF_BOARD, checks)
            plain(KICAD, left.settings.withoutVersions(BOARD_VERSIONS).without(USUAL_OF_BOARD))
        }
    }

    /** The reader for one board. */
    fun reader(): BoardSettingsReader = BoardSettingsReader(classes)
}

/** Takes the entries of a board that are settings, one after another. */
class BoardSettingsReader internal constructor(private val classes: ClassLines) {
    private val read = SettingsRead()
    private var rules: String? = null
    private var others: Json.Object = Json.Object(emptyMap())

    /** Reads the entry at [key], and says whether it is one of these. */
    fun read(key: String, node: YamlNode): Boolean {
        when (key) {
            "least" -> node.settings(LeastTable, read, DESIGN + "rules.")
            TRACK_WIDTHS -> read[WIDTHS] = node.line().trackWidths()
            VIA_SIZES -> read[VIAS] = node.lines(VIA_SIZE)
            PAIR_SIZES -> read[PAIRS] = node.lines(PAIR_SIZE)
            "teardrops" -> read[TEARDROPS] = node.teardrops()
            "net classes" -> read[CLASSES] = classes.read(node)
            TUNING -> read[PROFILES] = node.tuning()
            "rules" -> rules = node.rules()
            OWN_WORDS -> rules = node.text()
            "checks" -> node.severities(read, SEVERITIES_OF_BOARD)
            KICAD -> others = node.plain() as? Json.Object ?: node.fail("There should be entries here")
            else -> return false
        }
        return true
    }

    fun settings(): BoardSettings = BoardSettings(read.settings.withAll(others).withoutOldZoneNames().withVersions(BOARD_VERSIONS), rules)
}

private fun YamlWriter.trackWidths(left: SettingsLeft) {
    val widths = left.take(WIDTHS) { json ->
        (json as? Json.Array)?.items?.map { ((it as? Json.Number)?.value ?: return@take null) * MILLIMETRE }
    }
    if (widths.isNullOrEmpty()) return
    if (widths.any { abs(it) > Int.MAX_VALUE }) return left.put(WIDTHS, Json.Array(widths.map { decimal(it / MILLIMETRE) }))
    line(TRACK_WIDTHS) { widths.forEach { length(it.roundToInt()) } }
}

private fun LineReader.trackWidths(): Json {
    val widths = ArrayList<Json>()
    while (!isAtEnd) widths += decimal(length() / MILLIMETRE)
    return Json.Array(widths)
}

private fun YamlWriter.teardrops(left: SettingsLeft) {
    val places = TEARDROP_PLACES.values
    val all = left.take(TEARDROPS) { json ->
        objects(json)?.associateBy { it.text("td_target_name") }?.takeIf { it.size == places.size && it.keys.containsAll(places) }
    } ?: return
    section("teardrops") {
        for ((word, name) in TEARDROP_PLACES) {
            val values = TEARDROP.take(SettingsLeft(all.getValue(name)))
            if (!values.isEmpty) written(word, values)
        }
    }
}

private fun YamlNode.teardrops(): Json {
    val said = map { it }
    for ((key, node) in said) if (key !in TEARDROP_PLACES) node.unknown(key)
    return Json.Array(
        TEARDROP_PLACES.map { (word, name) ->
            val read = said[word]?.let { TEARDROP.read(it.line()).settings } ?: TEARDROP.usual()
            read.with("td_target_name", Json.Text(name))
        },
    )
}
