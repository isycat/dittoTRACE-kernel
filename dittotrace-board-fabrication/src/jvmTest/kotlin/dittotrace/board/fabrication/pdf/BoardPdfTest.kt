package dittotrace.board.fabrication.pdf

import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.kicadBook
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardPdfTest {
    private val book = kicadBook("../../../demos/pic_programmer/pic_programmer")
    private val board = book.facts.board
    private val copper = BoardPage.each(board, LayerSet.of(listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER)), mirrorsBack = true)
    private val stamp = ExportStamp("2026-01-31T12:00:00Z", "1")

    /** The file as text, each byte one character, with its streams unpacked. */
    private fun read(options: BoardPdfOptions): String {
        val file = assertNotNull(boardPdf(book, options, stamp))
        assertEquals("pic_programmer.pdf", file.name)
        return STREAM.replace(file.content.toString(Charsets.ISO_8859_1)) { match ->
            val out = ByteArrayOutputStream()
            InflaterOutputStream(out).use { it.write(match.groupValues[1].toByteArray(Charsets.ISO_8859_1)) }
            "stream\n" + out.toString(Charsets.ISO_8859_1) + "\nendstream"
        }
    }

    private fun count(what: String, file: String) = file.split(what).size - 1

    @Test
    fun eachLayerHasItsPageAndTheBackIsSeenFromBehind() {
        val file = read(BoardPdfOptions(copper))
        assertEquals(2, count("/Type /Page ", file))
        assertContains(file, "/Title (top_layer)")
        assertContains(file, "/Title (bottom_layer)")
        assertContains(file, "/Title (SERIAL PIC PROGRAMMER)")
        assertEquals(1, count("\n-0.000283464567 0 0 -0.000283464567 ", file))
        assertContains(file, "0.7843 0.2039 0.2039 rg")
        assertContains(file, "0.302 0.498 0.7686 rg")
    }

    @Test
    fun holesAreWhiteInPadsUnlessNotWanted() {
        val page = copper.take(1)
        val hole = "1 1 1 rg"
        assertTrue(hole in read(BoardPdfOptions(page)))
        assertTrue(hole !in read(BoardPdfOptions(page, holes = BoardPdfOptions.HoleMarks.NONE)))
        assertTrue(read(BoardPdfOptions(page)) != read(BoardPdfOptions(page, holes = BoardPdfOptions.HoleMarks.SMALL)))
    }

    @Test
    fun aBoardCanFillThePaper() {
        val file = read(BoardPdfOptions(copper.take(1), scale = null, drawingSheet = null))
        val scale = Regex("""q\n([\d.]+) 0 0""").findAll(file).last().groupValues[1].toDouble() / 0.000283464567
        val across = board.paper.widthInMillimetres * 0.8 / scale
        assertTrue(across in 160.0..230.0, "$across mm")
    }

    @Test
    fun aDrawingToMakeTheBoardByListsHolesAndLayers() {
        val outline = listOf(BoardPage("Outline", listOf(Layer.EDGE_CUTS)))
        val file = read(BoardPdfOptions(outline, hasDrillMaps = true, hasStack = true, colors = null))
        assertEquals(4, count("/Type /Page ", file))
        for (title in listOf("Outline", "Holes PTH", "Holes NPTH", "Board")) assertContains(file, "/Title ($title)")
    }

    @Test
    fun withoutPagesThereIsNoFile() {
        assertNull(boardPdf(book, BoardPdfOptions(emptyList()), stamp))
    }

    private companion object {
        val STREAM = Regex("(?<=/FlateDecode /Length \\d{1,9} >>\n)stream\n(.*?)\nendstream(?=\nendobj)", RegexOption.DOT_MATCHES_ALL)
    }
}
