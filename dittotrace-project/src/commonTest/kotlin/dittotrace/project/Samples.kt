package dittotrace.project

import dittotrace.board.Footprint
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.files.readBoard
import dittotrace.expressions.Surroundings
import dittotrace.model.Lookup
import dittotrace.netlist.NetlistSource
import dittotrace.schematic.Schematic
import dittotrace.schematic.connectivity.Connectivity
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** A directory whose files are [files], by path. */
internal class MemoryDirectory(private val files: Map<String, ByteArray>) : ProjectDirectory {
    override fun read(path: String): ByteArray? = files[path]

    override fun list(path: String): List<String> {
        val start = if (path.isEmpty()) "" else "$path/"
        return files.keys.filter { it.startsWith(start) }.map { it.removePrefix(start) }
            .map { if ('/' in it) it.substringBefore('/') + "/" else it }.distinct()
    }
}

internal fun directory(vararg files: Pair<String, String>) = MemoryDirectory(files.associate { it.first to it.second.encodeToByteArray() })

internal fun assertSameFiles(expected: Map<String, ByteArray>, actual: Map<String, ByteArray>) {
    assertEquals(expected.keys.sorted(), actual.keys.sorted())
    for ((path, bytes) in expected) assertContentEquals(bytes, actual[path], path)
}

/** An id that is easy to write: [n] in its last digits. */
internal fun id(n: Int): String = "00000000-0000-4000-8000-" + "$n".padStart(12, '0')

private fun pin(number: String, x: Int, turn: Int) = "(pin passive line (at $x 0 $turn) (length 2.54) (name \"\") (number \"$number\"))"

private val LIBRARY = """
    (symbol "T:R" (in_bom yes) (on_board yes) (property "Reference" "R" (at 0 0 0)) (property "Value" "R" (at 0 0 0))
      (symbol "R_1_1" ${pin("1", -10, 0)} ${pin("2", 10, 180)}))
""".trimIndent()

internal fun resistor(id: Int, reference: String, y: Int, sheet: String = "/${id(900)}", variants: String = "") = """
    (symbol (lib_id "T:R") (at 100 $y 0) (unit 1) (in_bom yes) (on_board yes) (dnp no) (uuid "${id(id)}")
      (property "Reference" "$reference" (at 100 $y 0)) (property "Value" "1k" (at 100 $y 0))
      (property "Footprint" "T:R_0603" (at 100 $y 0)) (property "Datasheet" "${'$'}{KIPRJMOD}/docs/$reference.pdf" (at 100 $y 0))
      (instances (project "amp" (path "$sheet" (reference "$reference") (unit 1) $variants))))
""".trimIndent()

private fun label(name: String, x: Int, y: Int, id: Int) =
    "(global_label \"$name\" (shape input) (at $x $y 0) (effects (font (size 1.27 1.27))) (uuid \"${id(id)}\"))"

internal fun sheet(id: Int, items: String) =
    "(kicad_sch (version 20250114) (generator \"t\") (uuid \"${id(id)}\") (paper \"A4\") (lib_symbols $LIBRARY) $items)"

private const val SMALL = """(variant (name "Small") (field (name "Footprint") (value "T:R_0402")) (field (name "Value") (value "2k")))"""

/** Three resistors in a row, of which the second is another one in the variant Small. */
internal val SCHEMATIC = sheet(
    900,
    resistor(1, "R1", 100) + resistor(2, "R2", 120, variants = SMALL) + resistor(3, "R3", 140) +
        label("IN", 90, 100, 11) + label("MID", 110, 100, 12) + label("MID", 90, 120, 13) + label("OUT", 110, 120, 14) +
        label("OUT", 90, 140, 15) + label("GND", 110, 140, 16),
)

internal const val SETTINGS = """{
  "board": {"design_settings": {"rules": {"min_clearance": 0.2}, "drc_exclusions": []}},
  "meta": {"filename": "amp.kicad_pro", "version": 3},
  "net_settings": {
    "classes": [{"name": "Default", "clearance": 0.2, "track_width": 0.25}, {"name": "Power", "clearance": 0.3, "track_width": 1.0}],
    "meta": {"version": 5},
    "netclass_patterns": [{"netclass": "Power", "pattern": "GND"}]
  },
  "schematic": {"variants": [{"name": "Small", "description": "Tiny parts"}]},
  "text_variables": {"REV": "A"}
}
"""

internal const val EMPTY_BOARD =
    """(kicad_pcb (version 20241229) (generator "t") (general (thickness 1.6)) (paper "A4") (layers (0 "F.Cu" signal) (2 "B.Cu" signal)
      (5 "F.SilkS" user) (25 "Edge.Cuts" user) (35 "F.Fab" user)))"""

internal val PLAIN = directory("amp.kicad_pro" to SETTINGS, "amp.kicad_sch" to SCHEMATIC, "amp.kicad_pcb" to EMPTY_BOARD)

internal fun amp(): Project = openProject(PLAIN, "amp.kicad_pro").project

internal fun source(schematic: Schematic) =
    NetlistSource(schematic, Connectivity(StillWorld).update(schematic, ""), StillWorld, "", { emptySet() })

internal fun Project.source(): NetlistSource = source(checkNotNull(loadSchematic()).schematic)

/** A library of resistors in two sizes. */
internal val FOOTPRINTS = FootprintLibraries { id ->
    if (id.name !in setOf("R_0603", "R_0402")) return@FootprintLibraries Lookup.NoItem
    val pads = listOf("1" to -1, "2" to 1).joinToString("") { (number, x) ->
        "(pad \"$number\" smd rect (at $x 0) (size 1 1) (layers \"F.Cu\"))"
    }
    val board = """(kicad_pcb (version 20241229) (generator "t") (layers (0 "F.Cu" signal) (2 "B.Cu" signal) (5 "F.SilkS" user) (35 "F.Fab" user))
        (footprint "$id" (layer "F.Cu") (at 0 0) (property "Reference" "REF**" (at 0 -2 0) (layer "F.SilkS"))
          (property "Value" "R" (at 0 2 0) (layer "F.Fab")) $pads))"""
    Lookup.Found(readBoard(board.encodeToByteArray()).value.all<Footprint>().single())
}

/** This with all of its boards updated from the schematic. */
internal fun Project.updated(): Project =
    updated(source(), FOOTPRINTS).entries.fold(this) { project, (board, update) -> project.withBoard(board, update.board) }
