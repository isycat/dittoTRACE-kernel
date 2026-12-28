package dittotrace.board.view

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.drawing.FontSource
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.drawing.TitleBlock
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BoardTextsTest {
    private val cached = "(property \"NAME\" \"of the board\")"

    private fun shown(text: String, items: String, variables: Map<String, String>) =
        texts(board(items), BoardProject(variables = variables)).shown(text, Layer.FRONT_SILK)

    @Test
    fun variablesOfTheProjectComeBeforeThoseTheBoardKeeps() {
        assertEquals("of the project", shown("\${NAME}", cached, mapOf("NAME" to "of the project")))
        assertEquals("of the board", shown("\${NAME}", cached, emptyMap()))
        assertEquals("of the board", texts(board(cached)).variable("NAME"))
    }

    @Test
    fun theTitleBlockComesBeforeTheProject() {
        assertEquals("Board", shown("\${TITLE}", "(title_block (title \"Board\"))", mapOf("TITLE" to "Project")))
    }

    @Test
    fun textAroundAVariableStays() {
        assertEquals("Version: 3.5", shown("Version: \${VERSION}", cached, mapOf("VERSION" to "3.5")))
        assertEquals("Version: 4.0", shown("Version: \${VERSION}", cached, mapOf("VERSION" to "4.0")))
        assertEquals("\${UNKNOWN}", shown("\${UNKNOWN}", cached, emptyMap()))
    }

    @Test
    fun aBoardNamesItsVariant() {
        val board = board("(property \"A\" \"a\")").copy(variants = mapOf("Production" to "Production build"))
        val shown = listOf("Production", "").map { texts(board, variant = it).filled("\${VARIANT}|\${VARIANT_DESC}") }
        assertEquals(listOf("Production|Production build", "|"), shown)
    }

    @Test
    fun cellsKnowWhereTheyAre() {
        val texts = texts(board(""))
        val names = listOf(0 to 0, 0 to 25, 0 to 26, 0 to 51, 0 to 52, 0 to 701, 0 to 702, 1 to 26).map { (row, column) ->
            texts.shownInCell("\${ADDR}", Layer.FRONT_SILK, row, column)
        }
        assertEquals(listOf("A1", "Z1", "AA1", "AZ1", "BA1", "ZZ1", "AAA1", "AA2"), names)
    }

    @Test
    fun aTextFollowsTheFootprintItNames() {
        val before = view(footprint("U1", "10k") + text("\${U1:VALUE}") + text("plain") + barcode("\${U1:VALUE}"))
        assertEquals("10k", before.textAt(1))
        val footprint = before.board.items[0] as Footprint
        val fields = footprint.fields.map {
            if (it.name ==
                "Value"
            ) {
                it.copy(text = it.text.copy(content = it.text.content.copy(text = "100k")))
            } else {
                it
            }
        }
        val after = before.of(before.board.edited { put(0, footprint.copy(fields = fields)) })
        assertEquals("100k", after.textAt(1))
        assertSame(before[ItemKey(2)], after[ItemKey(2)])
        assertEquals("100k", ((after[ItemKey(3)] as DrawnItem).form as BarcodeForm).text)
    }

    @Test
    fun nothingIsMadeAnewWithoutAnEdit() {
        val before = view(footprint("U1", "10k") + text("\${U1:VALUE}"))
        assertSame(before[ItemKey(1)], before.of(before.board)[ItemKey(1)])
        val moved = before.board.items[1] as BoardText
        val after = before.of(before.board.edited { put(1, moved.copy(at = moved.at + moved.at)) })
        assertNotSame(before[ItemKey(1)], after[ItemKey(1)])
        assertSame(before[ItemKey(0)], after[ItemKey(0)])
    }

    @Test
    fun textsAboutTheirOwnFootprintAreNotMadeAnew() {
        val own = line("F.Fab", 0.0, 0.0, 1.0, 0.0) + "(fp_text user \"\${REFERENCE}\" (at 0 0 0) (layer \"F.Fab\"))"
        val before = view(footprint("U1", "10k", own) + footprint("U2", "\${U1:VALUE}") + text("\${TITLE}") + text("plain"))
        val plain = before.board.items[3] as BoardText
        val after = before.of(before.board.edited { put(3, plain.copy(at = plain.at + plain.at)) })
        assertSame(before[ItemKey(0)], after[ItemKey(0)])
        assertNotSame(before[ItemKey(1)], after[ItemKey(1)])
        assertSame(before[ItemKey(2)], after[ItemKey(2)])
        val titled = after.of(after.board.copy(titleBlock = TitleBlock(title = "New")))
        assertNotSame(after[ItemKey(2)], titled[ItemKey(2)])
    }

    @Test
    fun aVariableOfTheBoardCanNameAFootprint() {
        val named = "(property \"RATED\" \"\${U1:VALUE}\")"
        val before = view(named + footprint("U1", "10k") + text("\${RATED}") + text("plain"))
        val plain = before.board.items[2] as BoardText
        val after = before.of(before.board.edited { put(2, plain.copy(at = plain.at + plain.at)) })
        assertEquals("10k", after.textAt(1))
        assertNotSame(before[ItemKey(1)], after[ItemKey(1)])
    }

    @Test
    fun thePartsOfALargeFootprintAreFoundByWhereTheyAre() {
        val pads = (0 until 100).joinToString("") { "(pad \"$it\" smd rect (at ${it % 10} ${it / 10}) (size 0.5 0.5) (layers \"F.Cu\"))" }
        val view = view(footprint("U1", "10k", pads))
        val found = ArrayList<PlacedItem>()
        view.forEach(Layer.FRONT_COPPER, Box(-MM / 4, 3 * MM, MM, 3 * MM + 1)) { found += it }
        assertEquals(setOf("30", "31"), found.map { (it as PadItem).item.number }.toSet())
        assertTrue(found.all { it === view[it.key] })
    }

    private fun BoardView.textAt(handle: Int): String {
        val text = this[ItemKey(handle)]!!.item as BoardText
        return texts.shown(text.content.text, text.layer)
    }

    private fun text(text: String) = "(gr_text \"$text\" (at 5 5 0) (layer \"F.SilkS\") (effects (font (size 1 1) (thickness 0.15))))"

    private fun barcode(text: String) =
        "(barcode (at 9 9) (layer \"F.SilkS\") (size 5 5) (text \"$text\") (text_height 1.5) (type qr) (ecc_level M))"

    @Test
    fun aPenThinnerThanAskedForBeginsElsewhere() {
        val asked = TextFormat(size = Point(1_000_000, 1_000_000), thickness = 600_000, horizontal = HorizontalAlign.LEFT)
        fun start(thickness: Int) =
            TextForm("I", Point.ZERO, asked.copy(thickness = thickness), FontSource.NONE).penLines().minOf { minOf(it.a.x, it.b.x) }
        assertEquals(start(asked.penWidth()), start(asked.thickness))
        assertTrue(asked.penWidth() < asked.thickness)
    }
}
