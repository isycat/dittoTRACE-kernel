package dittotrace.pdf

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.model.Bytes
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfFileTest {
    private val facts = PdfFacts("Amp (rev B)", "2026-01-31T12:00:00+01:00", "dittoTRACE 1")
    private val paper = RealPoint(254.0, 127.0)

    private fun page(isMirrored: Boolean = false) = PdfPage(paper, PdfPlacement(unitsPerMillimetre = 1e6, isMirrored = isMirrored))

    private fun PdfPage.text() = content().decodeToString()

    private fun file(pages: List<PdfPage>, bookmarks: List<PdfBookmark> = emptyList()) =
        pdfFile(facts, pages, bookmarks).joinToString("") { it.toUByte().toInt().toChar().toString() }

    private fun path(vararg lines: Segment) = PdfPath().also { lines.forEach(it::add) }

    @Test
    fun everyObjectIsWhereTheListSaysItIs() {
        val file = file(listOf(page(), page()))
        val table = file.substring(file.substringAfter("startxref\n").substringBefore('\n').toInt()).lines()
        assertEquals("xref", table[0])
        val count = table[1].substringAfter(' ').toInt()
        for (number in 1 until count) {
            val place = table[2 + number].take(10).toInt()
            assertEquals("$number 0 obj", file.substring(place).lineSequence().first())
        }
        assertContains(file, "/Size $count ")
        assertContains(file, "/MediaBox [0 0 720 360]")
        assertContains(file, "/Count 2 >>")
    }

    @Test
    fun aFileThatAsksToPrintKeepsAllThatItHad() {
        val before = pdfFile(facts, listOf(page()))
        val after = before.askingToPrint()
        assertContentEquals(before, after.copyOf(before.size))
        val news = after.copyOfRange(before.size, after.size).decodeToString()
        assertContains(news, "/Type /Catalog /Pages 1 0 R /PageLayout /SinglePage /OpenAction << /S /Named /N /Print >> >>")
        val list = news.substringAfter("startxref\n").substringBefore('\n').toInt()
        val lines = after.decodeToString(list, after.size).lines()
        assertEquals("xref", lines[0])
        val number = lines[1].substringBefore(' ')
        assertContains(news, "/Root $number 0 R")
        assertTrue(after.decodeToString(lines[2].take(10).toInt(), after.size).startsWith("$number 0 obj\n<< /Type /Catalog"))
        val place = news.substringAfter("/Prev ").substringBefore(' ').toInt()
        assertEquals("xref", before.decodeToString(place, place + 4))
    }

    @Test
    fun theFileSaysWhatItIsAndWhenItWasMade() {
        val file = file(listOf(page()))
        assertContains(file, "/Title (Amp \\(rev B\\))")
        assertContains(file, "/CreationDate (D:20260131120000+01'00')")
        assertEquals("D:20260131120000Z", pdfTime("2026-01-31T12:00:00.25Z"))
        assertEquals("<FEFF00B5D83DDE00>", pdfText("µ\uD83D\uDE00"))
    }

    @Test
    fun theSamePagesMakeTheSameBytes() {
        fun make() = pdfFile(facts, listOf(page().also { it.stroke(path(Segment(Point.ZERO, Point(1, 1))), 0) }))
        assertContentEquals(make(), make())
    }

    @Test
    fun numbersHaveNoExponent() {
        assertEquals("0", pdfNumber(-0.00001))
        assertEquals("-0.5", pdfNumber(-0.5))
        assertEquals("0.000283464567", pdfNumber(72 / 25.4 / 10_000, places = 12))
        assertEquals("33110236.25", pdfNumber(33110236.25))
    }

    @Test
    fun linesThatGoOnAreOnePath() {
        val page = page()
        page.stroke(
            path(
                Segment(Point(0, 0), Point(1_000_000, 0)),
                Segment(Point(1_000_000, 0), Point(1_000_000, 2_000_000)),
                Segment(Point(0, 5_000_000), Point(0, 6_000_000)),
            ),
            width = 200_000,
        )
        assertContains(page.text(), "2000 w\n0 0 m\n10000 0 l\n10000 20000 l\n0 50000 m\n0 60000 l\nS\n")
    }

    @Test
    fun colorsAndWidthsAreSaidOnceAndAgainAfterAChangeOfPlace() {
        val page = page()
        val line = path(Segment(Point.ZERO, Point(1_000_000, 0)))
        fun draw() = repeat(2) {
            page.take(Color(1.0, 0.0, 0.0, alpha = 0.5))
            page.stroke(line, 100_000)
        }
        draw()
        page.placement = page.placement.copy(scale = 2.0)
        draw()
        assertEquals(2, Regex("1 0 0 RG").findAll(page.text()).count())
        assertEquals(2, Regex("1000 w").findAll(page.text()).count())
        assertEquals(2, Regex("/A0 gs").findAll(page.text()).count())
        assertContains(file(listOf(page)), "/A0 << /Type /ExtGState /CA 0.5 /ca 0.5 >>")
    }

    @Test
    fun aMirroredPageStartsAtItsRightSide() {
        assertContains(page(isMirrored = true).text(), "-0.000283464567 0 0 -0.000283464567 720 360 cm")
        assertContains(page().text(), "0.000283464567 0 0 -0.000283464567 0 360 cm")
    }

    @Test
    fun circlesAreFourCurvesThatStayCloseToThem() {
        val page = page()
        page.fill(PdfPath().also { it.addCircle(Point(10_000_000, 10_000_000), 5_000_000.0) })
        val curves = page.text().lines().filter { it.endsWith(" c") }.map { line -> line.dropLast(2).split(' ').map { it.toInt() } }
        assertEquals(4, curves.size)
        assertEquals(listOf(150_000, 127_614, 127_614, 150_000, 100_000, 150_000), curves[0])
        assertTrue(page.text().endsWith("h\nf*\nQ\n"))
    }

    private fun drawn(diameter: Int, width: Int, isFilled: Boolean = false, style: LineStyle = LineStyle.SOLID): String {
        val page = page()
        val black = Color(0.0, 0.0, 0.0)
        val circle = Graphic(Figure.Circle(Point(50_000, 50_000), Point(50_000 + diameter / 2, 50_000)), Stroke(width, style))
        PdfPen(page, error = 100).draw(circle, black, black.takeIf { isFilled })
        return page.text().substringAfter(" rg\n")
    }

    @Test
    fun circlesOfAPenWiderThanTheyAreHaveNoHole() {
        assertTrue(drawn(diameter = 10_000, width = 1000).endsWith("h\nS\nQ\n"))
        val wide = drawn(diameter = 10_000, width = 10_000)
        assertEquals(0 to 1, wide.split("S\n").size - 1 to wide.split("f*\n").size - 1)
        assertContains(wide, "600 500 m")
    }

    @Test
    fun aCircleCanHaveAnInsideAnOutlineOrBoth() {
        fun signs(text: String) = text.lines().filter { it == "S" || it == "f*" }
        assertEquals(listOf("f*", "S"), signs(drawn(10_000, 1000, isFilled = true)))
        assertEquals(listOf("f*"), signs(drawn(10_000, -1, isFilled = true)))
    }

    @Test
    fun brokenLinesOfNoWidthAreWhole() {
        assertContains(drawn(10_000, 0, style = LineStyle.DASH), "h\nS\n")
        assertContains(drawn(10_000, 100, style = LineStyle.DASH), " l\nS\n")
    }

    @Test
    fun wordsCanBeFoundWhereTheyAreDrawn() {
        val page = page()
        val format = TextFormat(Point(1_000_000, 1_000_000), thickness = 150_000, horizontal = HorizontalAlign.LEFT)
        PdfPen(page, error = 1000).draw("~{R}10 µF", Point(5_000_000, 5_000_000), format, Color(0.0, 0.0, 0.0))
        assertContains(page.text(), "BT 3 Tr ")
        assertContains(page.text(), "/T0 10000 Tf\n<010203040506> Tj\nET")
        assertContains(page.words.fonts.single().unicodeMap(), "6 beginbfchar\n<01> <0052>\n")
        assertContains(page.words.fonts.single().unicodeMap(), "<05> <00B5>")
    }

    @Test
    fun aFontIsFullAfter255Letters() {
        val page = page()
        val text = CharArray(300) { (0x4E00 + it).toChar() }.concatToString()
        page.writeHidden(text, Point.ZERO, Point(30_000_000, 100_000))
        assertEquals(2, page.words.fonts.size)
        page.writeHidden(text, Point.ZERO, Point(30_000_000, 100_000))
        assertEquals(2, page.words.fonts.size)
    }

    @Test
    fun turnedWordsReadUpwards() {
        val page = page()
        page.writeHidden("A", Point(1_000_000, 2_000_000), Point(10_000, 10_000), Angle.QUARTER)
        assertContains(page.text(), " 0 -1 -1 0 10000 20000 Tm")
    }

    @Test
    fun linksAndBookmarksLeadToPages() {
        val first = page()
        val second = page()
        first.link(Box(0, 0, 25_400_000, 12_700_000), PdfTarget.Page(second))
        first.link(Box(0, 0, 25_400_000, 12_700_000), PdfTarget.Web("https://example.com/a(b)"))
        val parts = listOf(PdfBookmark("R1", second, Box(0, 0, 25_400_000, 25_400_000)), PdfBookmark("R2", second))
        val file = file(listOf(first, second), listOf(PdfBookmark("1: Main", first, children = parts)))
        assertContains(file, "/Rect [0 324 72 360] /Border [0 0 0] /Dest [3 0 R /Fit]")
        assertContains(file, "/URI (https://example.com/a\\(b\\))")
        assertTrue(Regex("""/Title \(R1\) /Parent \d+ 0 R /Next \d+ 0 R /Dest \[3 0 R /FitR 0 288 72 360]""").containsMatchIn(file))
        assertContains(file, "/Count -2")
        assertContains(file, "/PageMode /UseOutlines")
    }

    @Test
    fun whatIsNoPictureIsNotDrawn() {
        val page = page()
        assertFalse(page.draw(Bytes(ByteArray(100)), Point.ZERO, Point(1, 1)))
        assertFalse(page.draw(Bytes("BM and more".encodeToByteArray()), Point.ZERO, Point(1, 1)))
        assertEquals(0, page.pictures.size)
    }
}
