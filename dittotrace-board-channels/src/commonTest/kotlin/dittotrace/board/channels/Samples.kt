package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.RepeatOptions
import dittotrace.board.editing.Edge
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.expressions.Value
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.fail

internal const val MM = 1_000_000

internal fun mm(x: Double, y: Double) = Point((x * MM).rounded(), (y * MM).rounded())

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

internal fun factsOf(board: Board) = BoardFacts(BoardView(BoardTexts(board, StillWorld)))

private val random = Random(1)

internal fun channelsOf(board: Board) = Channels(factsOf(board), random)

internal fun kicadBoard(name: String): Board = readBoard(kicadFile("qa/data/pcbnew/$name.kicad_pcb")).value

/** A board with what [items] says in the words of a board file. */
internal fun boardOf(vararg items: String): Board = boardOf(items.asList())

internal fun boardOf(items: List<String>): Board {
    val layers = "(0 \"F.Cu\" signal) (2 \"B.Cu\" signal) (5 \"F.SilkS\" user) (7 \"B.SilkS\" user) (25 \"Edge.Cuts\" user)"
    val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) ${items.joinToString(" ")})"
    return readBoard(text.encodeToByteArray()).value
}

/** A footprint with a pad for each of [nets], numbered from 1. */
internal fun part(
    reference: String,
    vararg nets: String,
    at: String = "0 0",
    source: String = "TestLib:R",
    value: String = "",
    path: String = "",
    sheet: String = "",
    more: String = "",
): String {
    val pads = nets.withIndex().joinToString(" ") { (i, net) ->
        val own = if (net.isEmpty()) "" else "(net \"$net\")"
        "(pad \"${i + 1}\" smd circle (at ${2 * i} 0) (size 1 1) (layers \"F.Cu\") $own)"
    }
    val symbol = (if (path.isEmpty()) "" else "(path \"$path\")") + if (sheet.isEmpty()) "" else "(sheetname \"$sheet\")"
    val texts = "(property \"Reference\" \"$reference\" (at 0 -2 0) (layer \"F.SilkS\"))" +
        "(property \"Value\" \"$value\" (at 0 2 0) (layer \"F.SilkS\"))"
    return "(footprint \"$source\" (layer \"F.Cu\") (uuid \"${idOf(reference)}\") (at $at) $texts $symbol $more $pads)"
}

/** An id that stands for [name]. */
internal fun idOf(name: String): Uuid = Uuid.random(Random(name.hashCode()))

internal fun track(from: String, to: String, net: String = "", id: String = "$from $to", more: String = ""): String {
    val own = if (net.isEmpty()) "" else "(net \"$net\")"
    return "(segment (start $from) (end $to) (width 0.25) (layer \"F.Cu\") $own (uuid \"${idOf(id)}\") $more)"
}

internal fun silkLine(from: String, to: String, id: String = "$from $to"): String =
    "(gr_line (start $from) (end $to) (stroke (width 0.15) (type solid)) (layer \"F.SilkS\") (uuid \"${idOf(id)}\"))"

internal fun silkRectangle(from: String, to: String, id: String = "$from $to"): String =
    "(gr_rect (start $from) (end $to) (stroke (width 0.15) (type solid)) (fill no) (layer \"F.SilkS\") (uuid \"${idOf(id)}\"))"

internal fun group(name: String, vararg members: String): String = group(name, members.asList())

internal fun group(name: String, members: List<String>): String =
    "(group \"$name\" (uuid \"${idOf(name)}\") (members ${members.joinToString(" ") { "\"${idOf(it)}\"" }}))"

internal fun Board.handle(name: String): Int = handles.getValue(idOf(name))

internal fun Board.part(reference: String): Footprint = all<Footprint>().first { it.reference == reference }

/** The handles of the footprints with [references]. */
internal fun Board.parts(vararg references: String): Map<Int, Footprint> = parts(references.asList())

internal fun Board.parts(references: Collection<String>): Map<Int, Footprint> {
    val found = HashMap<Int, Footprint>()
    items.forEach { handle, item -> if (item is Footprint && item.reference in references) found[handle] = item }
    return found
}

internal fun Board.group(name: String): Group = all<Group>().single { it.name == name }

internal fun Channels.areaFor(source: String): Channel = areas.first { it.rule?.source?.name == source }

internal fun ChannelMatch.pairs(): Map<Int, Int> = when (this) {
    is ChannelMatch.Same -> pairs
    is ChannelMatch.Different -> fail(reasons.joinToString("\n"))
}

/** The board with the layout of [reference] repeated for each of [targets]. */
internal fun Channels.repeated(
    reference: Channel,
    targets: Collection<Channel>,
    options: RepeatOptions = RepeatOptions(),
    isLinked: Boolean = false,
): Board {
    val matches = targets.associateWith { match(reference, it) }.filterValues { it is ChannelMatch.Same }
    return withRepeated(reference, matches.mapValues { it.value as ChannelMatch.Same }, options, isLinked)
}
