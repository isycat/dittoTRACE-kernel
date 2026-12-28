package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Pad
import dittotrace.board.RepeatOptions
import dittotrace.board.RuleArea
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.plus
import dittotrace.testkit.Variations
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.test.Test
import kotlin.test.assertEquals

/** Sets every property of items to other values, one at a time, so that none is forgotten when something new is added to the model. */
class EveryPropertyTest {
    private val variations = Variations()
    private val met = ConcurrentHashMap.newKeySet<String>()
    private val told = ConcurrentHashMap.newKeySet<String>()
    private val lost = ConcurrentSkipListMap<String, String>()

    @Test
    fun everyPropertyOfEveryItemIsKept() {
        val boards = SOURCES.map { kicadBoard("qa/data/pcbnew/$it") }
        for (board in boards) board.items.forEach { _, item -> variations.learn(item) }
        learnRareValues()
        val covered = HashSet<String>()
        val samples = arrayListOf(Board(items = Table.of(listOf<BoardItem>(ARROW))) to ARROW as BoardItem)
        for (board in boards) {
            board.items.forEach { _, item ->
                val features = variations.features(item).map { "${item::class.simpleName} $it" }
                if (covered.addAll(features)) samples += board to item
            }
        }
        samples.parallelStream().forEach { (board, item) -> vary(board, item) }
        assertEquals("", lost.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        assertEquals(DRAWN_BY_FONT, variations.unknown, "without a value to try")
        assertEquals(NOT_KEPT, (met - told).toSortedSet(), "without a trace in a file")
    }

    private fun learnRareValues() {
        for (name in variations.unknown) if (name.endsWith(".properties")) variations.learn(name, mapOf("note" to Variations.TEXT))
        for (name in listOf("isNotInPositionFiles", "isNotInSimulation")) variations.learn("FootprintVariant.$name", true)
        for (name in listOf("clearance", "maskMargin", "pasteMargin")) variations.learn("FootprintOverrides.$name", LENGTH)
        variations.learn("FootprintOverrides.pasteMarginRatio", -0.125)
        variations.learn("BoardPicture.opacity", 0.5)
        variations.learn("Footprint.comments", listOf("# ${Variations.TEXT}"))
        variations.learn("Footprint.groups", listOf(Group(LINK, "group", emptyList())))
        variations.learn("Footprint.stackup", Layer.FRONT_COPPER + Layer.BACK_COPPER)
        variations.learn("PadShape.clearance", LENGTH)
        variations.learn("Pad.terminal", Pad.Terminal.SOURCE)
        variations.learn(
            "RuleArea.repetition",
            RuleArea.Repetition(LINK, RepeatOptions(routing = false, groupsItems = true, anchor = LINK)),
        )
    }

    /** Tries all that [item] can become, on a board of its own. */
    private fun vary(board: Board, item: BoardItem) {
        val kept = HashSet<Uuid>()
        board.addWithMembers(item, kept)
        val alone = board.edited { board.items.forEach { handle, other -> if (other.id !in kept) remove(handle) } }
        val plain = writeBoard(alone)
        val plainItems = itemsOf(alone)
        val handle = checkNotNull(alone.handles[item.id])
        for (variation in variations.of(item)) {
            val changed = alone.edited { set(handle, variation.value as BoardItem) }
            val written = runCatching { writeBoard(changed) }.getOrNull() ?: continue
            met += variation.property
            if (!written.contentEquals(plain) || (variation.property !in told && itemsOf(changed) != plainItems)) told += variation.property
            val result = runCatching { lostOf(changed, written) }.getOrElse { "$it" }
            val isSenseless = variation.property in SENSELESS || (variation.property == "LineEnding.style" && item != ARROW)
            if (result.isNotEmpty() && !isSenseless) lost.getOrPut(variation.property) { "${item::class.simpleName}: $result" }
        }
    }

    /** What is lost of [board], after what KiCad's files do not tell either. */
    private fun lostOf(board: Board, written: ByteArray): String {
        saved(board)
        val normal = runCatching { readBoard(written).value }.getOrNull() ?: return ""
        val (before, after) = differences(normal, saved(normal).board).partition { it.startsWith("-") }.toList().map(::linesOf)
        return ((before - after).map { "- $it" } + (after - before).map { "+ $it" }).take(MOST_SHOWN).joinToString(" ")
    }

    private fun itemsOf(board: Board): List<BoardItem>? = runCatching { saved(board).board.items.items }.getOrNull()

    private fun linesOf(blocks: List<String>) = blocks.flatMap { it.substring(1).lines() }.mapTo(LinkedHashSet()) { it.trim() }

    private fun Board.addWithMembers(item: BoardItem, to: MutableSet<Uuid>) {
        if (!to.add(item.id)) return
        val members = when (item) {
            is Group -> item.members
            is Generator -> item.members
            is Constraint -> item.members.map { it.id }
            else -> emptyList()
        }
        for (member in members) handles[member]?.let { addWithMembers(checkNotNull(items[it]), to) }
    }

    private companion object {
        val VARIANTS =
            listOf(
                "Footprint.attributes",
                "Footprint.variants",
                "FootprintVariant.fields",
                "FootprintVariant.isNotFitted",
                "FootprintVariant.isNotInBom",
            )
        val SOURCES = listOf(
            "api_kitchen_sink",
            "component_classes_drc",
            "issue14549",
            "issue22983/issue22983",
            "issue24735/issue24735",
            "issue24772/fw16_MCIO8i",
            "issue25626/constraints",
            "issue7567",
            "multichannel_nested",
            "odbpp/reverse_backdrill",
            "stitch_fp_rulearea",
            "variant_test/variant_test",
            "zone_thieving_track_bisection",
            "issue24758/issue24758",
            "issue4257",
            "issue24835/issue24835-min",
            "../downgrade/regressions/custom_pad_arc",
        )

        /** Properties whose other values here make no sense, and what is odd about them. */
        val SENSELESS = mapOf(
            "ColumnKind.word" to "there are only the kinds of columns that KiCad has",
            "FootprintField.name" to "two fields get the same name",
            "PadStack.mode" to "the shape on the front is missing",
            "PartUnit.name" to "two units get the same name",
            "TableBody.cells" to "a cell is missing",
            "TableBody.columnWidths" to "a column has no cells",
            "TableBody.rowHeights" to "a row has no cells",
        ) + VARIANTS.associateWith { "a variant in which nothing differs is none" }

        /** How a text looks in its font, which is made anew where it is missing. */
        val DRAWN_BY_FONT = setOf("BoardTextBox.drawn")
        val LINK = Uuid(1, 2)
        val ARROW = BoardShape(
            LINK,
            Graphic(
                Figure.Segment(Point(0, 0), Point(LENGTH, LENGTH)),
                startEnding = LineEnding(LineEnding.Style.ARROW, LENGTH, LENGTH),
                endEnding = LineEnding(LineEnding.Style.CIRCLE),
            ),
            Layer.FRONT_SILK,
        )
        const val LENGTH = 123_400
        const val MOST_SHOWN = 8

        /** Properties that follow from others, or that no file has. */
        val NOT_KEPT =
            sortedSetOf("Arc.center", "ColumnKind.isUsual", "ColumnKind.label", "PadPrimitive.isFilled", "ReferencePoint.isLocked")
    }
}
