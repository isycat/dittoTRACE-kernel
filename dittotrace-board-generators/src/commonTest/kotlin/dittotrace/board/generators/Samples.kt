package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.Generator
import dittotrace.board.Nets
import dittotrace.board.Via
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.project.OpenedBoard
import dittotrace.board.project.openBoard
import dittotrace.board.rules.RuleBook
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

internal fun kicadBoard(name: String): OpenedBoard = assertNotNull(
    openBoard("qa/data/pcbnew/$name.kicad_pcb", StillWorld) { path -> runCatching { kicadFile(path) }.getOrNull() },
)

/** A board with [copper] layers and [items], [setup] in its file, [project] as its project file, and its own [rules]. */
internal fun bookOf(items: String = "", copper: Int = 4, setup: String = "", project: String = "{}", rules: String = ""): RuleBook {
    val inner = (1..copper - 2).joinToString(" ") { """(${2 + 2 * it} "In$it.Cu" signal)""" }
    val layers = """(0 "F.Cu" signal) $inner (2 "B.Cu" signal) (1 "F.Mask" user) (3 "B.Mask" user)"""
    val files = mapOf(
        "a.kicad_pcb" to """(kicad_pcb (version 20261217) (generator "test") (layers $layers) (setup $setup) $items)""",
        "a.kicad_pro" to project,
        "a.kicad_dru" to "(version 1) $rules",
    )
    val opened = assertNotNull(openBoard("a.kicad_pcb", StillWorld) { files[it]?.encodeToByteArray() })
    assertTrue(opened.ruleFaults.isEmpty())
    return opened.rules
}

internal fun mm(x: Double, y: Double): Point = Point(mm(x), mm(y))

internal fun mm(length: Double): Int = (length * 1e6).toInt()

internal fun reread(board: Board): Board = readBoard(writeBoard(board)).value

internal fun RuleBook.with(board: Board): RuleBook = after(board)

internal val Board.generator: Generator get() = all<Generator>().single()

internal fun Board.viasOf(generator: Generator): List<Via> = membersOf(generator).filterIsInstance<Via>()

internal fun newStack(): Generator = newGenerator(ViaStack.TYPE, ViaStack.NAME, Random(1))

internal fun RuleBook.stacked(stack: ViaStack, net: Int = Nets.NONE): Board = withViaStack(stack, newStack(), net, Random(2))

/** A stack of small vias from the front to the second layer below it. */
internal val SMALL = ViaStack(
    at = mm(10.0, 10.0),
    last = Layer.IN_2,
    diameter = mm(0.3),
    drill = mm(0.15),
)
