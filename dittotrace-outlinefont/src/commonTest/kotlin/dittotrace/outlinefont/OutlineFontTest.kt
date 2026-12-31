package dittotrace.outlinefont

import dittotrace.drawing.Bounds
import dittotrace.drawing.GlyphSink
import dittotrace.drawing.Placement
import dittotrace.drawing.RunStyle
import dittotrace.drawing.TextOutput
import dittotrace.drawing.TextRun
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutlineFontTest {
    private val faces = listOf("qa/resources/fonts/NotoSans-Regular.ttf", "thirdparty/libwmf/fonts/SourceSans3-Regular.otf")
        .flatMap { FontFace.read(kicadFile(it)) }
    private val library = FontLibrary(faces)
    private val noto = assertNotNull(library.find("Noto Sans", isBold = false, isItalic = false))
    private val size = Point(100_000, 100_000)

    private fun find(isBold: Boolean, isItalic: Boolean) = assertNotNull(library.find("noto sans", isBold, isItalic))

    private fun glyphs(
        text: String,
        font: dittotrace.drawing.Font = noto,
        style: RunStyle = RunStyle.PLAIN,
        placement: Placement = Placement.NONE,
    ): List<PolygonSet> {
        val glyphs = ArrayList<PolygonSet>()
        val sink = object : GlyphSink {
            override fun stroke(points: DoubleArray, size: Int) = error("an outline font has no strokes")

            override fun fill(outline: PolygonSet) {
                glyphs += outline
            }
        }
        font.layOut(TextRun(text), Point.ZERO, size, style, TextOutput(placement, sink))
        return glyphs
    }

    private fun end(text: String) = noto.layOut(TextRun(text), Point.ZERO, size, RunStyle.PLAIN).x

    private fun assertNear(expected: Box, box: Box, tolerance: Int = 200) {
        val far = listOf(expected.left - box.left, expected.top - box.top, expected.right - box.right, expected.bottom - box.bottom)
        assertTrue(far.all { abs(it) <= tolerance }, "$expected is not $box")
    }

    /** An em is 1.4 times the size, and this font divides it in 1000. */
    @Test
    fun glyphsAreAsLargeAsTheFontSays() {
        assertNear(Box(0, -100_380, 89_320, 0), glyphs("A").single().box)
        assertEquals(89_460, end("A"), 200)
        val (outside) = glyphs("%").single().polygons.filter { it.holeCount > 0 }
        assertEquals(1, outside.holeCount)
        assertEquals(1, glyphs("é").size)
        assertEquals(emptyList(), glyphs(" "))
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue(abs(expected - actual) <= tolerance, "$expected is not $actual")

    @Test
    fun textTakesTheRoomOfItsLetters() {
        assertEquals(end("P") + end("T"), end("PT"), 300)
        assertTrue(end("AV") < end("A") + end("V") - 1000)
        val bounds = Bounds()
        noto.layOut(TextRun("Ag"), Point.ZERO, size, RunStyle.PLAIN, TextOutput(bounds = bounds))
        assertNear(Box(0, -149_660, end("Ag"), 41_020), bounds.box, tolerance = 600)
        assertEquals(end("\tA"), 240_000 + end("A"))
        assertEquals(end("A\tA"), 240_000 + end("A"))
        assertEquals(end("ABC\tA"), 480_000 + end("A"))
    }

    @Test
    fun scriptsAreSmallerAndOffTheLine() {
        val plain = glyphs("x").single().box
        val low = glyphs("x", style = RunStyle(script = RunStyle.Script.SUBSCRIPT)).single().box
        val high = glyphs("x", style = RunStyle(script = RunStyle.Script.SUPERSCRIPT)).single().box
        assertEquals((plain.height * 0.64).toInt(), low.height.toInt(), 200)
        assertEquals(low.width, high.width)
        assertEquals(22_400, low.bottom, 200)
        assertEquals(-40_320, high.bottom, 200)
    }

    @Test
    fun missingStylesAreMadeUp() {
        val plain = glyphs("H").single().box
        val bold = glyphs("H", find(isBold = true, isItalic = false)).single().box
        assertEquals(plain.width.toInt() + 391, bold.width.toInt(), 20)
        assertEquals(plain.left, bold.left, 20)
        val italic = glyphs("H", find(isBold = false, isItalic = true)).single().box
        assertEquals(plain.height, italic.height)
        assertTrue(italic.width > plain.width + 10_000)
    }

    @Test
    fun textIsTurnedAndMirrored() {
        val plain = glyphs("L").single().box
        val turned = glyphs("L", placement = Placement(Point.ZERO, Angle.QUARTER, isMirrored = false)).single().box
        assertNear(Box(plain.top, -plain.right, plain.bottom, -plain.left), turned, tolerance = 1)
        val mirrored = glyphs("L", placement = Placement(Point.ZERO, Angle.ZERO, isMirrored = true)).single().box
        assertNear(Box(-plain.right, plain.top, -plain.left, plain.bottom), mirrored, tolerance = 1)
    }

    @Test
    fun fontsAreFoundByName() {
        assertIs<OutlineFont>(noto)
        assertEquals("SourceSans3-Regular", library.find("SourceSans3-Regular", isBold = false, isItalic = false)?.name)
        assertNull(library.find("Nowhere", isBold = false, isItalic = false))
        assertEquals(noto, library.find("Noto Sans", isBold = false, isItalic = false))
    }

    @Test
    fun sizesOfOtherProgramsAreTurnedIntoKicads() {
        assertEquals(1000 / 1.362 / 1.4, assertIs<OutlineFont>(noto).sizeForCell(1000.0), 1e-6)
    }
}
