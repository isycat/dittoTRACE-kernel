package dittotrace.board.rules

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.board.view.PlacedItem
import dittotrace.expressions.Surroundings
import dittotrace.model.Layer
import dittotrace.nets.NetClasses
import kotlin.test.assertEquals

internal const val MM = 1_000_000

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** A board of four copper layers and what [items] says in the words of a board file. */
internal fun board(items: String, layers: String = LAYERS): Board =
    readBoard("(kicad_pcb (version 20260101) (generator \"test\") (layers $layers) $items)".encodeToByteArray()).value

internal const val LAYERS = "(0 \"F.Cu\" signal) (4 \"In1.Cu\" signal) (6 \"In2.Cu\" signal) (2 \"B.Cu\" signal) (31 \"F.CrtYd\" user) " +
    "(35 \"F.Fab\" user) (13 \"F.Paste\" user) (5 \"F.SilkS\" user)"

internal fun facts(board: Board, classes: NetClasses = NetClasses(), variant: String = ""): BoardFacts =
    BoardFacts(BoardView(BoardTexts(board, StillWorld, variant = variant)), classes)

/** Asks conditions about the items of a board, which go by the order they come in. */
internal class Asked(val facts: BoardFacts) {
    constructor(items: String) : this(facts(board(items)))

    val items: List<PlacedItem> = buildList { facts.view.forEach { add(it) } }
    private val memo = RuleMemo(facts)

    /** The first item for which [test] holds. */
    fun item(test: (PlacedItem) -> Boolean): PlacedItem = items.first(test)

    fun item(kind: ItemKind): PlacedItem = item { it.kind == kind }

    fun value(text: String, a: PlacedItem? = null, b: PlacedItem? = a, layer: Layer = Layer.UNDEFINED): RuleValue {
        val parsed = RuleCondition.parse(text)
        val condition = checkNotNull(parsed.condition) { "$text: ${parsed.faults}" }
        return condition.value(RuleQuestion(memo, a, b, layer))
    }

    fun check(text: String, expected: Boolean, a: PlacedItem, b: PlacedItem = a, layer: Layer = Layer.UNDEFINED) =
        assertEquals(if (expected) 1.0 else 0.0, value(text, a, b, layer).number, text)
}
