package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.checks.Violation
import dittotrace.board.files.readBoard
import dittotrace.board.project.openBoard
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.model.Lookup
import dittotrace.model.Uuid
import dittotrace.netlist.Netlist
import dittotrace.netlist.files.readKicadNetlist
import kotlin.random.Random

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** An id that is easy to write: [n] in its last digits. */
internal fun id(n: Int): String = "00000000-0000-4000-8000-" + "$n".padStart(12, '0')

internal fun uuid(n: Int): Uuid = checkNotNull(Uuid.parse(id(n)))

internal fun board(items: String): Board = readBoard(
    """
    (kicad_pcb (version 20261217) (generator "test") (layers (0 "F.Cu" signal) (2 "B.Cu" signal) (1 "F.Mask" user) (5 "F.SilkS" user)
      (35 "F.Fab" user)) $items)
    """.trimIndent().encodeToByteArray(),
).value

/** A resistor as a board file has it, whose pads are [pads]: number and net. */
internal fun resistor(
    reference: String,
    vararg pads: Pair<String, String>,
    symbol: Int? = null,
    value: String = "1k",
    source: String = "TestLib:R_0603",
    extra: String = "",
): String {
    val copper = pads.withIndex().joinToString("") { (i, pad) ->
        val net = if (pad.second.isEmpty()) "" else "(net \"${pad.second}\")"
        "(pad \"${pad.first}\" smd rect (at ${2 * i} 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\") $net)"
    }
    return """
        (footprint "$source" (layer "F.Cu") (at 100 100) (property "Reference" "$reference" (at 0 -2 0) (layer "F.SilkS"))
          (property "Value" "$value" (at 0 2 0) (layer "F.Fab")) ${symbol?.let { "(path \"/${id(it)}\")" }.orEmpty()} $extra $copper)
    """.trimIndent()
}

/** A part as a netlist file has it, whose symbol is the one of id [symbol]. */
internal fun component(
    reference: String,
    symbol: Int,
    value: String = "1k",
    footprint: String = "TestLib:R_0603",
    sheet: String = "/",
    extra: String = "",
): String =
    """(comp (ref "$reference") (value "$value") (footprint "$footprint") $extra (sheetpath (names "/") (tstamps "$sheet")) (tstamps "${id(
        symbol,
    )}"))"""

internal fun net(name: String, vararg pins: String, type: String = "passive"): String =
    pins.joinToString("", "(net (code 1) (name \"$name\")", ")") {
        "(node (ref \"${it.substringBefore('.')}\") (pin \"${it.substringAfter('.')}\") (pintype \"$type\"))"
    }

internal fun netlist(components: String = "", nets: String = "", rest: String = ""): Netlist =
    readKicadNetlist("(export (version \"E\") (components $components) (nets $nets) $rest)".encodeToByteArray())

/** Libraries that hold [footprints]. */
internal fun libraries(vararg footprints: String) = FootprintLibraries { id ->
    footprints.map { board(it).all<Footprint>().single() }.find { it.source == id }?.let { Lookup.Found(it) } ?: Lookup.NoItem
}

internal val DEFAULT_LIBRARY = libraries(
    resistor("REF**", "1" to "", "2" to ""),
    resistor("REF**", "1" to "", "2" to "", source = "TestLib:R_0805"),
    resistor("REF**", "1" to "", "2" to "", source = "TestLib:R_1206"),
)

internal fun Board.updatedBy(netlist: Netlist, options: BoardUpdateOptions = BoardUpdateOptions()): BoardUpdate =
    updated(netlist, DEFAULT_LIBRARY, options, Random(1))

internal fun Board.footprint(reference: String): Footprint = all<Footprint>().single { it.reference == reference }

internal fun Board.netOf(reference: String, pad: String): String = nets.name(footprint(reference).pads.first { it.number == pad }.net)

internal fun Board.differencesFrom(netlist: Netlist, project: String = "{}", variant: String = ""): List<Violation> =
    differences(openBoard(this, "test.kicad_pcb", Json.parse(project) as Json.Object, null, StillWorld, variant).rules, netlist)

/** Any answer that suits [question], and whether it is one that takes copper off. */
internal fun Random.answerTo(question: Question, names: List<String>): Answer = when (question) {
    is Question.CopperLeft -> listOf(
        Answer.Remove,
        Answer.Keep("OWN${nextInt(1_000_000)}"),
        Answer.IsNet(names.random(this)),
    ).random(this)
    is Question.Split -> Answer.IsNet(question.successors.random(this))
    is Question.SameName -> listOf(Answer.IsNet(question.net), Answer.IsAnother).random(this)
    is Question.OwnName -> listOf(Answer.IsNet(question.net), Answer.Keep("OWN${nextInt(1_000_000)}")).random(this)
    is Question.Joined -> listOf(Answer.Remove, Answer.Keep()).random(this)
    is Question.AreaOnSeveral -> listOf(Answer.Remove, Answer.Keep(), Answer.IsNet(question.nets.random(this))).random(this)
    is Question.BothChanged -> listOf(Answer.Schematic, Answer.Board).random(this)
    is Question.PartGone -> listOf(Answer.Remove, Answer.Keep()).random(this)
    is Question.TakenOff -> listOf(Answer.PutBack, Answer.LeaveOut).random(this)
    is Question.OtherFootprint, is Question.Merged -> Answer.Schematic
}
