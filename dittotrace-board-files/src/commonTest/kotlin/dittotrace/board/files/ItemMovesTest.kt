package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.TurnOver
import dittotrace.board.Via
import dittotrace.board.flipped
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Each kind of item, moved about. */
class ItemMovesTest {
    private val center = Point(103 * MM, 47 * MM)

    private fun Board.each(change: (BoardItem) -> BoardItem) = edited {
        this@each.items.forEach { handle, item -> set(handle, change(item)) }
    }

    private fun words(text: String) = text.split(' ', ')', '\n')

    /** A nanometre is lost where an arc's middle is found anew, and angles may differ by a full turn. */
    private fun isNear(a: String, b: String): Boolean = abs(a.toDouble() - b.toDouble()).let { it < 2e-6 || it == 360.0 }

    @Test
    fun itemsComeBackToWhereTheyWere() {
        for (name in listOf("api_kitchen_sink", "custom_pads")) {
            val board = kicadBoard(name)
            val text = writeBoard(board).decodeToString()
            fun check(times: Int, change: (BoardItem) -> BoardItem) {
                val changed = (1..times).fold(board) { last, _ ->
                    last.each(change).also { assertNotEquals(text, writeBoard(it).decodeToString()) }
                }
                val pairs = words(text).zip(words(writeBoard(changed.each(change)).decodeToString()))
                for ((before, after) in pairs) if (before != after) assertTrue(isNear(before, after), "$before $after")
            }
            assertEquals(text, writeBoard(board.each { item -> item.moved(center).moved(-center) }).decodeToString())
            check(3) { item -> item.rotated(center, Angle.QUARTER) }
            for (flip in Flip.entries) check(1) { item -> item.flipped(center, TurnOver(flip, board.layers.copperCount)) }
        }
    }

    @Test
    fun layersAreTurnedOver() {
        val board = readText(
            """(kicad_pcb (version 20261217)
              (layers (0 "F.Cu" signal) (4 "In1.Cu" signal) (6 "In2.Cu" signal) (2 "B.Cu" signal) (5 "F.SilkS" user) (7 "B.SilkS" user))
              (segment (start 0 0) (end 1 0) (width 0.2) (layer "F.Cu") (net "") (uuid "00000000-0000-0000-0000-000000000001"))
              (gr_line (start 0 0) (end 1 0) (layer "F.SilkS") (uuid "00000000-0000-0000-0000-000000000002"))
              (via blind (at 0 0) (size 0.6) (drill 0.3) (layers "F.Cu" "In1.Cu") (tenting (front yes) (back no)) (net "")
                (uuid "00000000-0000-0000-0000-000000000003")))
            """,
        )
        val turned = board.each { it.flipped(Point.ZERO, TurnOver(Flip.LEFT_RIGHT, 4)) }.all<BoardItem>()
        assertEquals(listOf(Layer.BACK_COPPER, Layer.BACK_SILK), turned.take(2).map { it.layers.single() })
        val via = turned[2] as Via
        assertEquals(Layer.inner(2) to Layer.BACK_COPPER, via.first to via.last)
        assertEquals(listOf(false, true), listOf(via.stack.front.hasMask, via.stack.back.hasMask))
    }

    private fun table(columns: List<Int>, rows: List<Int>): BoardTable {
        val cells = rows.indices.flatMap { row -> columns.indices.map { row to it } }.joinToString("\n") { (row, column) ->
            val (x, y) = columns.take(column).sum() to rows.take(row).sum()
            """(table_cell "${"AB"[column]}${row + 1}" (start $x $y) (end ${x + columns[column]} ${y + rows[row]}) (margins 0 0 0 0) (span 1 1)
              (layer "F.SilkS") (effects (font (size 1 1) (thickness 0.1))) (uuid "00000000-0000-0000-0000-0000000001$row$column"))"""
        }
        val sizes = "(column_widths ${columns.joinToString(" ")}) (row_heights ${rows.joinToString(" ")})"
        val text = """(kicad_pcb (version 20261217) (layers (0 "F.Cu" signal) (2 "B.Cu" signal) (5 "F.SilkS" user) (7 "B.SilkS" user))
            (table (column_count 2) (uuid "00000000-0000-0000-0000-000000000009") (layer "F.SilkS")
            (border (external yes) (header yes) (stroke (width 0.1) (type solid)))
            (separators (rows yes) (cols yes) (stroke (width 0.1) (type solid))) $sizes (cells $cells)))"""
        return readText(text).all<BoardTable>().single()
    }

    private val BoardTable.middles: Map<String, Point>
        get() = body.cells.associate { it.box.content.text to it.box.outline.box().center }

    @Test
    fun aTableIsTurnedOverAlongTheAxisAskedFor() {
        fun texts(flip: Flip): List<String> = table(listOf(10, 10), listOf(4, 4)).flipped(Point.ZERO, TurnOver(flip, 2)).let { table ->
            (table as BoardTable).middles.entries.sortedWith(compareBy({ it.value.y }, { it.value.x })).map { it.key }
        }
        assertEquals(listOf("B1", "A1", "B2", "A2"), texts(Flip.LEFT_RIGHT))
        assertEquals(listOf("A2", "B2", "A1", "B1"), texts(Flip.TOP_BOTTOM))
    }

    @Test
    fun aTurnedTableTiltsAsEverythingElseWhenTurnedOver() {
        for (degrees in listOf(30.0, 45.0)) {
            for (flip in Flip.entries) {
                val table = table(listOf(10, 30), listOf(4, 12)).rotated(Point.ZERO, Angle(degrees)) as BoardTable
                val turned = table.flipped(center, TurnOver(flip, 2)) as BoardTable
                val apart = (turned.body.cells[0].box.content.format.angle.degrees + degrees).mod(180.0)
                assertTrue(apart < 0.01 || apart > 179.99, "$apart")
                val back = (turned.flipped(center, TurnOver(flip, 2)) as BoardTable).middles
                for ((text, middle) in table.middles) assertTrue(back.getValue(text).distanceTo(middle) <= 1000)
            }
        }
    }
}
