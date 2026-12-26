package dittotrace.board.placement

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.files.readBoard
import dittotrace.board.moved
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.expressions.Surroundings
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import dittotrace.work.StopSign
import dittotrace.work.Stopped
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MM = 1_000_000

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

private fun mm(x: Int, y: Int) = Point(x * MM, y * MM)

private fun idOf(name: String): Uuid = Uuid.random(Random(name.hashCode()))

/** A square footprint of 2 mm with one pad for each of [nets], all in its middle. */
private fun part(name: String, at: String, vararg nets: String, side: String = "F", kind: String = "smd", more: String = ""): String {
    val layers = if (kind == "smd") "\"$side.Cu\"" else "\"*.Cu\""
    val drill = if (kind == "smd") "" else "(drill 0.4)"
    val pads = nets.joinToString(" ") { "(pad \"1\" $kind rect (at 0 0) (size 2 2) $drill (layers $layers) (net \"$it\"))" }
    return "(footprint \"P\" (layer \"$side.Cu\") (uuid \"${idOf(name)}\") $more (at $at) $pads)"
}

private const val EDGE = "(gr_rect (start 0 0) (end 40 20) (stroke (width 0.1) (type solid)) (fill no) (layer \"Edge.Cuts\"))"

private fun boardOf(vararg items: String): Board {
    val layers = "(0 \"F.Cu\" signal) (2 \"B.Cu\" signal) (5 \"F.SilkS\" user) (25 \"Edge.Cuts\" user)"
    val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) ${items.joinToString(" ")})"
    return readBoard(text.encodeToByteArray()).value
}

private fun viewOf(board: Board) = BoardView(BoardTexts(board, StillWorld))

private fun autoplacer(board: Board, stop: StopSign = StopSign.NEVER, progress: (Double) -> Unit = {}) =
    Autoplacer(RuleBook(BoardFacts(viewOf(board))), stop = stop, progress = progress)

private fun Board.footprint(id: Uuid) = items[handles.getValue(id)] as Footprint

private fun Board.at(name: String): Point = footprint(idOf(name)).at

class AutoplacerTest {
    private fun placed(board: Board, vararg names: String) = autoplacer(board).placed(names.map(::idOf))

    @Test
    fun partsGoNextToWhatTheyConnectTo() {
        val result = placed(boardOf(EDGE, part("a", "20 10", "n"), part("b", "100 100", "n")), "b")
        assertEquals(emptyList(), result.unplaced)
        // Their pads are 2 mm wide, with half a step of room around both, and 0.2 mm of clearance around that of the first.
        assertEquals(3 * MM, (result.board.at("b") - mm(20, 10)).length)
        assertEquals(mm(20, 10), result.board.at("a"))
    }

    @Test
    fun levelAndUprightConnectionsAreBest() {
        val board = boardOf(EDGE, part("a", "10 10", "n"), part("b", "10 13", "x"), part("c", "13 10", "x"), part("d", "100 100", "n"))
        val at = placed(board, "d").board.at("d")
        assertTrue(at == mm(7, 10) || at == mm(10, 7), "$at")
    }

    @Test
    fun partsWithManyConnectionsGoFirst() {
        val fixed = arrayOf(part("a", "5 10", "n", "m"), part("b", "100 100", "n"), part("c", "100 100", "n", "m"))
        val result = placed(boardOf(EDGE, *fixed), "b", "c").board
        assertEquals(3 * MM, (result.at("c") - mm(5, 10)).length)
        assertTrue(result.at("b") != result.at("c"))
    }

    @Test
    fun theOtherSideIsFreeUnlessPadsGoThrough() {
        fun distance(kind: String): Int {
            val board = boardOf(EDGE, part("a", "20 10", "n", kind = kind), part("b", "100 100", "n", side = "B"))
            return (placed(board, "b").board.at("b") - mm(20, 10)).length
        }
        assertEquals(0, distance("smd"))
        assertEquals(3 * MM, distance("thru_hole"))
    }

    @Test
    fun drawingsAndTheEdgeAreKeptClear() {
        val line = "(gr_line (start 20 -5) (end 20 25) (stroke (width 0.2) (type solid)) (layer \"F.SilkS\"))"
        val near = placed(boardOf(EDGE, line, part("a", "60 1", "n"), part("b", "19 10", "m"), part("c", "100 100", "m")), "c").board
        assertTrue(near.at("c").x <= 16 * MM || near.at("c").x >= 22 * MM, "${near.at("c")}")
        // The part to be near is beyond the corner.
        val corner = placed(boardOf(EDGE, part("a", "40 20", "n"), part("b", "100 100", "n")), "b").board.at("b")
        assertTrue(corner.x <= 39 * MM && corner.y <= 19 * MM, "$corner")
    }

    @Test
    fun whatFindsNoPlaceStays() {
        val large = "(fp_rect (start -30 -30) (end 30 30) (stroke (width 0.1) (type solid)) (fill no) (layer \"F.SilkS\"))"
        val board = boardOf(EDGE, part("a", "100 100", "n", more = large), part("b", "100 100", "n", more = "(locked yes)"))
        val result = placed(board, "a", "b")
        assertEquals(listOf(idOf("a")), result.unplaced)
        assertSame(board, result.board)
        val open = placed(boardOf(part("a", "100 100", "n")), "a")
        assertEquals(listOf(idOf("a")), open.unplaced)
    }

    @Test
    fun partsOutsideAreFound() {
        val board = boardOf(EDGE, part("a", "20 10", "n"), part("b", "41 10", "n"), part("c", "-1 0", "n"))
        assertEquals(setOf(idOf("b"), idOf("c")), autoplacer(board).outside().toSet())
    }

    @Test
    fun saysHowFarItIsAndStops() {
        val board = boardOf(EDGE, part("a", "100 100", "n"), part("b", "100 100", "n"))
        val heard = ArrayList<Double>()
        autoplacer(board) { heard += it }.placed(board.all<Footprint>().map { it.id })
        assertEquals(heard.sorted(), heard)
        assertEquals(1.0, heard.last())
        assertFailsWith<Stopped> { autoplacer(board, { true }).placed(listOf(idOf("a"))) }
    }

    @Test
    fun placesOfBoardsAreThoseOfKicad() {
        val read = readBoard(kicadFile("qa/data/pcbnew/pns_regressions/boards/pic_programmer.kicad_pcb")).value
        val wanted = mapOf(
            "5a212ad4" to mm(112, 120),
            "5a2a01d8" to mm(92, 73),
            "5a2a02a0" to mm(163, 57),
            "5a286264" to mm(139, 58),
            "5a228a38" to mm(147, 59),
            "5a217ac4" to mm(123, 109),
            "5a250be4" to mm(114, 53),
            "5a250bf8" to mm(123, 53),
            "5a217a4c" to mm(119, 123),
            "5a217a88" to mm(120, 126),
            "5a250c20" to mm(192, 112),
            "5a250c34" to mm(142, 50),
            "5a295fb8" to mm(146, 105),
            "5403301c" to mm(228, 134),
        )
        fun wantedOf(id: Uuid) = wanted[id.toString().takeLast(8)]
        val ids = read.all<Footprint>().map { it.id }.filter { wantedOf(it) != null || it.toString().endsWith("541e1940") }
        val away = read.edited { for (id in ids) set(read.handles.getValue(id), read.footprint(id).moved(mm(600, 0))) }
        val result = autoplacer(away).placed(ids)
        assertEquals(listOf("541e1940"), result.unplaced.map { it.toString().takeLast(8) })
        for (id in ids - result.unplaced.toSet()) assertEquals(wantedOf(id), result.board.footprint(id).at, "$id")
        assertApart(result.board, ids - result.unplaced.toSet())
    }

    /** Checks that the footprints of [ids] are on the board and clear of all others on their side. */
    private fun assertApart(board: Board, ids: List<Uuid>) {
        val view = viewOf(board)
        val outline = AreaIndex(BoardOutline.of(board).area)
        val all = board.all<Footprint>().map { view[ItemKey(board.handles.getValue(it.id))] as FootprintItem }
        for (item in all.filter { it.item.id in ids }) {
            val box = item.form.boxWithoutTexts
            assertTrue(outline.contains(box.origin) && outline.contains(box.end), "$box")
            for (other in all) {
                val isApart = other === item || other.item.layer != item.item.layer || !other.form.boxWithoutTexts.intersects(box)
                assertTrue(isApart, "${item.item.reference} ${other.item.reference}")
            }
        }
    }
}
