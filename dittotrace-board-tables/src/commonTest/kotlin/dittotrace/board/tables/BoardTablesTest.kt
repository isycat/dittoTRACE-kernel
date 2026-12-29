package dittotrace.board.tables

import dittotrace.board.Board
import dittotrace.board.BoardTableCell
import dittotrace.board.DrillFilter
import dittotrace.board.DrillMap
import dittotrace.board.DrillSymbols
import dittotrace.board.GeneratedTable
import dittotrace.board.TableColumn
import dittotrace.board.TableUnit
import dittotrace.board.Via
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.moved
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.drawing.Figure
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

class BoardTablesTest {
    private fun via(x: Double, drill: Double, more: String = "", layers: String = "\"F.Cu\" \"B.Cu\"", kind: String = "") =
        "(via $kind (at $x 0) (size ${drill * 2}) (drill $drill) (layers $layers) $more)"

    private val holes = via(0.0, 0.3) + via(5.0, 0.3) + via(20.0, 0.6) +
        "(footprint \"\" (layer \"F.Cu\") (at 30 0) (pad \"\" np_thru_hole circle (at 0 0) (size 3.2 3.2) (drill 3.2) (layers \"*.Cu\")))"

    private fun board(items: String): Board {
        val inner = (1..4).joinToString("") { "(${2 * it + 2} \"In$it.Cu\" signal) " }
        val layers = "(0 \"F.Cu\" signal) $inner(2 \"B.Cu\" signal) (39 \"User.1\" user) (19 \"Cmts.User\" user)"
        return readBoard("(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) $items)".encodeToByteArray()).value
    }

    private fun Board.facts() = BoardFacts(BoardView(BoardTexts(this, StillWorld)))

    private fun Board.with(more: String): Board = edited { board(more).items.items.forEach(::add) }

    private val charted by lazy {
        assertNotNull(board(holes).facts().withNewTable(GeneratedTable.Holes(), Layer.USER_1, Point.ZERO))
    }

    private val Board.table: GeneratedTable get() = items.items.filterIsInstance<GeneratedTable>().single()

    private val Board.tableHandle: Int get() = items.handles.first { items[it] is GeneratedTable }

    private fun GeneratedTable.texts(): List<List<String>> = body.cells.map { it.box.content.text }.chunked(body.columnCount)

    private fun GeneratedTable.rowOf(text: String): Int = texts().indexOfFirst { text in it }

    private fun Board.styled(row: Int): Board = edited {
        val table = get(tableHandle) as GeneratedTable
        fun BoardTableCell.bold() = copy(
            box = box.copy(
                content = box.content.copy(format = box.content.format.copy(isBold = true, size = Point(2_500_000, 2_500_000))),
            ),
        )
        val cells = table.body.cells.mapIndexed { i, cell -> if (i / table.body.columnCount == row) cell.bold() else cell }
        set(tableHandle, table.copy(body = table.body.copy(cells = cells)))
    }

    private fun GeneratedTable.isBold(row: Int) = body.cell(row, 0).box.content.format.isBold

    private fun Board.reloaded(): Board = readBoard(writeBoard(this)).value

    @Test
    fun holesAreGroupedBySizeAndPlating() {
        val table = charted.table
        assertEquals(
            listOf(
                listOf("SYM", "DRILL DIA", "SLOT W x L", "PLATED", "OPS", "FROM / TO"),
                listOf("", "0.300 mm", "\u2014", "Yes", "2", "F.Cu / B.Cu"),
                listOf("", "0.600 mm", "\u2014", "Yes", "1", "F.Cu / B.Cu"),
                listOf("", "3.200 mm", "\u2014", "No", "1", "F.Cu / B.Cu"),
                listOf("4 OPS / 4 SITES", "", "", "", "", ""),
            ),
            table.texts(),
        )
        val source = table.source as GeneratedTable.Holes
        assertEquals(0 to mapOf(1 to 0, 2 to 1, 3 to 2), source.markColumn to source.marks)
        assertEquals("v1|d300000|s-|p1|L0-31|k0|m0:0:0:0/0:0:0:0", table.rowKeys[1])
        assertEquals(table.rowKeys.values.toSet(), charted.setup.drillSymbols.marks.keys)
    }

    @Test
    fun aTableFollowsTheBoard() {
        assertSame(charted, charted.facts().withTablesUpdated())
        val more = charted.with(via(40.0, 0.45)).facts().withTablesUpdated()
        assertEquals(listOf("0.300 mm", "0.450 mm", "0.600 mm", "3.200 mm"), more.table.texts().subList(1, 5).map { it[1] })
        // The marks that were there stay, and the new holes get the next.
        assertEquals(mapOf(1 to 0, 2 to 3, 3 to 1, 4 to 2), (more.table.source as GeneratedTable.Holes).marks)
        assertSame(more, more.facts().withTablesUpdated())
    }

    @Test
    fun cellsStayTheSameCells() {
        val more = charted.with(via(40.0, 0.45)).facts().withTablesUpdated().table
        val before = charted.table
        for (size in listOf("0.300 mm", "0.600 mm", "3.200 mm", "DRILL DIA")) {
            assertEquals(before.body.cell(before.rowOf(size), 1).box.id, more.body.cell(more.rowOf(size), 1).box.id)
        }
        assertEquals(more.body.cells.size, more.body.cells.distinctBy { it.box.id }.size)
    }

    @Test
    fun looksFollowTheGroupAndNotTheRow() {
        val row = charted.table.rowOf("3.200 mm")
        val styled = charted.styled(row)
        val more = styled.with(via(40.0, 0.15)).facts().withTablesUpdated().table
        assertEquals(row + 1, more.rowOf("3.200 mm"))
        assertTrue(more.isBold(row + 1))
        assertFalse(more.isBold(row))
        assertFalse(more.isBold(1))
        val fewer = styled.edited {
            for (handle in styled.items.handles) if ((styled.items[handle] as? Via)?.drill == 300_000) remove(handle)
        }.facts().withTablesUpdated().table
        assertEquals(row - 1, fewer.rowOf("3.200 mm"))
        assertTrue(fewer.isBold(row - 1))
        assertEquals("2 OPS / 2 SITES", fewer.texts().last()[0])
    }

    @Test
    fun looksAndKeysOutliveAFile() {
        val styled = charted.styled(3).reloaded()
        assertEquals(charted.table.rowKeys, styled.table.rowKeys)
        assertEquals(charted.table.columns, styled.table.columns)
        val rebuilt = assertNotNull(styled.facts().withTableChanged(styled.tableHandle) { it.copy(precision = 2) }).table
        assertEquals(3, rebuilt.rowOf("3.20 mm"))
        assertTrue(rebuilt.isBold(3))
        assertEquals(2_500_000, rebuilt.body.cell(3, 0).box.content.format.size.y)
    }

    @Test
    fun aShortViaHasARowOfItsOwn() {
        val short = board(holes + via(10.0, 0.3, layers = "\"In1.Cu\" \"In2.Cu\"", kind = "buried"))
        val table = assertNotNull(short.facts().withNewTable(GeneratedTable.Holes(), Layer.USER_1, Point.ZERO)).table
        assertEquals(4, table.rowKeys.values.toSet().size)
        assertTrue(table.texts().any { "In1.Cu / In2.Cu" in it })
    }

    @Test
    fun aWidenedHoleIsDrilledTwiceAtOnePlace() {
        val widened = "(backdrill (size 0.9) (layers \"B.Cu\" \"In4.Cu\"))"
        val pad = "(pad \"1\" thru_hole circle (at 0 0) (size 1.2 1.2) (drill 0.6) (layers \"*.Cu\") $widened)"
        val board = board("(footprint \"\" (layer \"F.Cu\") (at 30 0) $pad)")
        val table = assertNotNull(board.facts().withNewTable(GeneratedTable.Holes(), Layer.USER_1, Point.ZERO)).table
        assertEquals(listOf("0.600 mm" to "1", "0.900 mm" to "1"), table.texts().subList(1, 3).map { it[1] to it[4] })
        assertEquals("2 OPS / 1 SITES", table.texts().last()[0])
    }

    @Test
    fun aTableIsWhereItIsPut() {
        val outline = charted.table.body.cells.first().box.outline as Figure.Rectangle
        assertEquals(Point.ZERO, outline.start)
        val end = (charted.table.body.cells.last().box.outline as Figure.Rectangle).end
        assertTrue(end.x > end.y, "$end")
        val placed = Point(60_000_000, 40_000_000)
        val moved = charted.edited {
            set(charted.tableHandle, charted.table.moved(placed))
        }.with(via(40.0, 0.45)).facts().withTablesUpdated()
        assertEquals(placed, (moved.table.body.cells.first().box.outline as Figure.Rectangle).start)
    }

    @Test
    fun columnsTakeTheirCellsAlong() {
        val table = charted.table
        val kinds = GeneratedTable.DRILL_COLUMNS.associateBy { it.word }
        val columns = listOf("operation_count", "tolerance", "drill_diameter").map { TableColumn(kinds.getValue(it)) }
        val changed = assertNotNull(
            charted.facts().withTableChanged(charted.tableHandle) {
                it.copy(
                    columns = columns,
                    unit = TableUnit.MIL,
                    precision = 0,
                    source = GeneratedTable.Holes(DrillFilter(unplated = false), false),
                )
            },
        ).table
        assertEquals(
            listOf(listOf("OPS", "TOLERANCE", "DRILL DIA"), listOf("2", "UNSPECIFIED", "12 mil"), listOf("1", "UNSPECIFIED", "24 mil")),
            changed.texts(),
        )
        assertEquals(table.body.cell(1, 4).box.id, changed.body.cell(1, 0).box.id)
        assertNotEquals(Uuid.NIL, changed.body.cell(1, 1).box.id)
        assertNull(charted.facts().withTableChanged(charted.tableHandle) { it.copy(columns = columns + columns[0]) })
        assertNull(charted.facts().withTableChanged(charted.tableHandle) { it.copy(layer = Layer.FRONT_COPPER) })
    }

    @Test
    fun theStackIsListedLayerByLayer() {
        val made = assertNotNull(board("").facts().withNewTable(GeneratedTable.Stack, Layer.USER_1, Point.ZERO))
        val texts = made.table.texts()
        assertEquals(listOf("Layer Name", "Type", "Material", "Thickness", "Color", "Epsilon R", "Loss Tangent"), texts[0])
        assertEquals(listOf("F.Cu", "Copper", "", "0.035 mm", "", "1", "0"), texts[1])
        assertEquals(listOf("Dielectric 1", "Core", "FR4", "0.278 mm", "Not specified", "4.5", "0.02"), texts[2])
        assertEquals("D:F.Cu:0", made.table.rowKeys[2])
        val thick = made.copy(setup = made.setup.copy(thickness = 3_000_000)).facts().withTablesUpdated().table
        assertEquals("0.558 mm", thick.texts()[2][3])
        assertEquals(made.table.body.cells.map { it.box.id }, thick.body.cells.map { it.box.id })
    }

    private fun columns(source: GeneratedTable.Source, vararg words: String) =
        words.map { word -> TableColumn(source.kinds.first { it.word == word }) }

    @Test
    fun aPlainTableSaysHolesInWords() {
        val pad = "(pad \"1\" thru_hole oval (at 0 0) (size 1.2 2.4) (drill oval 0.6 1.8) (layers \"*.Cu\"))"
        val board = board("$holes (footprint \"\" (layer \"F.Cu\") (at 50 0) $pad)")
        val source = GeneratedTable.Holes(hasTotals = false)
        val columns = columns(source, "symbol", "drill_diameter", "operation_count", "plating")
        val made = assertNotNull(board.facts().withNewTable(source, Layer.USER_1, Point.ZERO, columns, isPlain = true)).reloaded()
        val rows = made.table.texts().drop(1).map { it.drop(1) }
        assertEquals(listOf("0.3 mm", "2", "Plated"), rows.first())
        assertEquals(setOf("0.6 mm", "0.6 \u00d7 1.8 mm", "3.2 mm"), rows.drop(1).map { it[0] }.toSet())
        assertEquals("Bare", rows.first { it[0] == "3.2 mm" }[2])
        val inch = assertNotNull(made.facts().withTableChanged(made.tableHandle) { it.copy(unit = TableUnit.INCH) }).table
        assertEquals("0.0118 inch", inch.texts()[1][1])
    }

    @Test
    fun aPlainTableListsWhatTheBoardIsMadeOf() {
        val source = GeneratedTable.Stack
        val columns = columns(source, "layer", "material", "thickness")
        val made = assertNotNull(board("").facts().withNewTable(source, Layer.USER_1, Point.ZERO, columns, isPlain = true))
        val texts = made.table.texts()
        assertEquals(listOf("Front copper", "Copper", "0.035 mm"), texts[1])
        assertEquals(listOf("Core", "FR4", "0.278 mm"), texts[2])
        assertEquals("Inner 1", texts[3][0])
        assertEquals("Back copper", texts.last()[0])
        assertSame(made, made.facts().withTablesUpdated())
        val large = assertNotNull(made.facts().withTableText(made.tableHandle, 2_000_000)).table
        assertEquals(2_000_000, large.body.cell(1, 1).box.content.format.size.y)
        assertTrue(large.body.rowHeights.first() > made.table.body.rowHeights.first())
        val again = assertNotNull(made.edited { set(made.tableHandle, large) }.facts().withTableText(made.tableHandle, 1_000_000)).table
        assertEquals(made.table.body.rowHeights, again.body.rowHeights)
    }

    @Test
    fun aMapMarksEveryHoleWithoutAChart() {
        val board = board(holes)
        val map = DrillMap(Uuid.NIL, Layer.USER_1, offset = Point(50_000_000, 0), hasGuideCross = true)
        val marks = board.facts().marks(map)
        assertEquals(4, marks.size)
        assertEquals(setOf(50, 55, 70, 80), marks.map { it.at.x / 1_000_000 }.toSet())
        assertTrue(marks.all { it.figures.size > 2 && it.slot == null })
        assertTrue(board.setup.drillSymbols.marks.isEmpty())
        val letters = board.setup.drillSymbols.copy(policy = DrillSymbols.Policy.LETTERS)
        val lettered = board.copy(setup = board.setup.copy(drillSymbols = letters)).facts().marks(map)
        assertEquals(setOf("A", "B", "C"), lettered.map { it.text }.toSet())
    }

    @Test
    fun allShapesCanBeTold() {
        val shapes = (0 until MARK_SHAPES).map { markFigures(it, Point.ZERO, 1000).toString() }
        assertEquals(MARK_SHAPES, shapes.toSet().size)
    }
}
