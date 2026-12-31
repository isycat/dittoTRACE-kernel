package dittotrace.files

import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.FrameItem
import dittotrace.drawing.FrameItemBase
import dittotrace.drawing.FramePage
import dittotrace.drawing.FramePart
import dittotrace.drawing.FramePoint
import dittotrace.drawing.Paper
import dittotrace.drawing.partsOn
import dittotrace.geometry.RealPoint
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DrawingSheetTest {
    private val page = FramePage(Paper(Paper.Size.A3), isFirst = true, unitsPerMillimetre = 1000.0)

    private fun repeated(
        text: String,
        count: Int,
        x: Double = 60.0,
        y: Double = 60.0,
        step: RealPoint = RealPoint(2.0, 2.0),
    ): List<String> {
        val item = FrameItem.Text(FrameItemBase(count = count, step = step), FramePoint(x, y, FramePoint.Corner.TOP_LEFT), text)
        return DrawingSheet(listOf(item)).partsOn(page) { it }.map { assertIs<FramePart.Shape.Text>(it.shape).text }
    }

    @Test
    fun repeatedTextKeepsAllInstancesWithNegativeStep() {
        assertEquals(8, repeated("1", 8, step = RealPoint(-5.0, -5.0)).size)
    }

    @Test
    fun repeatedTextAnchoredInPageMarginKeepsItsRepeats() {
        val inside = repeated("1", 100, 25.0, 1.0, RealPoint(50.0, 0.0)).size
        assertTrue(inside > 1)
        assertEquals(inside, repeated("1", 100, 25.0, -2.5, RealPoint(50.0, 0.0)).size)
    }

    @Test
    fun repeatedLabelStepsLettersAndNumbersCleanly() {
        assertEquals(listOf("y", "z", "aa", "ab", "ac"), repeated("y", 5))
        assertEquals(listOf("19", "20", "21"), repeated("19", 3))
    }

    @Test
    fun repeatedLabelStepsPastNonAsciiCharacters() {
        assertEquals(listOf("1あ", "2あ", "3あ"), repeated("1あ", 3))
        assertEquals(listOf("１", "１", "１"), repeated("１", 3))
    }

    @Test
    fun filesAreReadAsTheyWereWritten() {
        val folder = "qa/data/"
        val names = listOf(
            "cli/basic_test/custom_ds",
            "eeschema/issue16836/Zeichnungsblatt_kreuz_cross",
            "eeschema/issue16836/pagelayout_default_ibfeew_logo",
            "eeschema/netlists/issue24220/cartiglio_IPSES",
        )
        for (name in names) {
            val sheet = readDrawingSheet(kicadFile("$folder$name.kicad_wks"))
            val written = writeDrawingSheet(sheet)
            assertTrue(sheet.items.isNotEmpty(), name)
            assertEquals(sheet, readDrawingSheet(written), name)
            assertContentEquals(written, writeDrawingSheet(readDrawingSheet(written)), name)
        }
    }

    @Test
    fun theUsualSheetFillsThePage() {
        val parts = usualDrawingSheet().partsOn(page) { it.replace("\${TITLE}", "Amplifier") }
        val texts = parts.mapNotNull { (it.shape as? FramePart.Shape.Text)?.text }
        assertTrue("Title: Amplifier" in texts)
        assertEquals(2 * 8, texts.count { it in "1".."8" && it.length == 1 })
        assertEquals(2 * 6, texts.count { it in "A".."F" && it.length == 1 })
        assertTrue(
            readDrawingSheet("(kicad_wks (version 20210606) (setup) (tbtext \"%T 5%% %C0\" (pos 1 1)))".encodeToByteArray())
                .items.single().let { (it as FrameItem.Text).text } == "\${TITLE} 5% \${COMMENT1}",
        )
    }
}
