package dittotrace.outlinefont

import dittotrace.drawing.TextRun
import dittotrace.geometry.RealPoint
import dittotrace.testkit.kicadFile
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What is expected is what HarfBuzz and FreeType, which KiCad uses, make of the same fonts. */
class FontFaceTest {
    private val noto = FontFace.read(kicadFile("qa/resources/fonts/NotoSans-Regular.ttf")).single()
    private val source = FontFace.read(kicadFile("thirdparty/libwmf/fonts/SourceSans3-Regular.otf")).single()

    private fun FontFace.shaped(text: String) = shape(TextRun(text)).joinToString(" ") { "${it.id}:${it.advance}" }

    private class Extent : GlyphPen {
        val x = ArrayList<Double>()
        val y = ArrayList<Double>()
        var contours = 0

        private fun add(vararg numbers: Double) = numbers.forEachIndexed { i, number -> if (i % 2 == 0) x += number else y += number }

        override fun moveTo(x: Double, y: Double) = add(x, y).also { contours++ }

        override fun lineTo(x: Double, y: Double) = add(x, y)

        override fun curveTo(control: RealPoint, end: RealPoint) = add(control.x, control.y, end.x, end.y)

        override fun curveTo(first: RealPoint, second: RealPoint, end: RealPoint) = add(first.x, first.y, second.x, second.y, end.x, end.y)
    }

    private fun FontFace.outline(text: String): List<Int> {
        val pen = Extent()
        assertTrue(draw(shape(TextRun(text)).single().id, pen))
        return listOf(pen.x.min(), pen.y.min(), pen.x.max(), pen.y.max()).map { it.roundToInt() } + pen.contours
    }

    @Test
    fun lettersStandCloserWhereTheirShapesLetThem() {
        assertEquals("36:599 57:560 36:569 55:486 36:639 53:622", noto.shaped("AVATAR"))
        assertEquals("2:530 23:501 2:489 21:496 2:544 19:569", source.shaped("AVATAR"))
        assertEquals("51:475 15:268 3:260 47:504 55:556", noto.shaped("P, LT"))
    }

    @Test
    fun someLettersAreWrittenAsOne() {
        assertEquals("1967:602 3:260 1970:946 3:260 1969:946", noto.shaped("fi ffl ffi"))
        assertEquals("687:577 39:255 1:200 42:542 687:577 36:246", source.shaped("ffl offi"))
        assertEquals(2, noto.shape(TextRun("f\u200Ci")).size)
    }

    @Test
    fun outlinesHaveTheirPlacesAndHoles() {
        assertEquals(
            listOf(OUTLINES_OF_NOTO, OUTLINES_OF_SOURCE),
            listOf(noto, source).map { face ->
                "Ag&éΩ%".map { face.outline("$it") }
            },
        )
    }

    @Test
    fun fontsTellTheirNames() {
        assertTrue("Noto Sans" in noto.families)
        assertTrue("Source Sans 3" in source.families, source.families.toString())
        assertFalse(noto.isBold || noto.isItalic)
        assertEquals(400, source.weight)
        assertEquals(FontFace.Embedding.INSTALLABLE, noto.embedding)
    }

    /** This font has its signs where no letters are, and says so. */
    @Test
    fun symbolsAreFoundUnderLetters() {
        val symbols = FontFace.read(kicadFile("qa/resources/fonts/symbol_pua_test.ttf")).single()
        assertTrue(symbols.shape(TextRun("A")).single().id > 0)
    }

    @Test
    fun brokenFilesDoNoHarm() {
        val bytes = kicadFile("qa/resources/fonts/NotoSans-Regular.ttf")
        assertEquals(emptyList(), FontFace.read(ByteArray(100)))
        for (size in listOf(12, 300, 5_000, 100_000)) {
            for (face in FontFace.read(bytes.copyOf(size))) face.shape(TextRun("AV fi")).forEach { face.draw(it.id, Extent()) }
        }
        for (step in listOf(97, 1009)) {
            val broken = bytes.copyOf()
            for (i in 1000 until broken.size step step) broken[i] = (broken[i] + 77).toByte()
            for (face in FontFace.read(broken)) face.shape(TextRun("AVATAR ffi é")).forEach { face.draw(it.id, Extent()) }
        }
    }

    @Test
    fun arabicLettersJoin() {
        val glyphs = "سلام".map { ShapedGlyph(1, it.code, ShapedGlyph.Kind.BASE) }
        joinLetters(glyphs)
        val (alone, last, first, between) = listOf(1, 2, 4, 8)
        assertEquals(listOf(first, between, last, alone), glyphs.map { it.forms })
        assertTrue(WritingScript.of(glyphs).isLeftward)
    }

    private companion object {
        val OUTLINES_OF_NOTO =
            listOf(
                listOf(0, 0, 638, 717, 2),
                listOf(55, -240, 530, 546, 2),
                listOf(53, -10, 730, 725, 3),
                listOf(55, -10, 513, 766, 3),
                listOf(38, 0, 745, 725, 1),
                listOf(49, -10, 782, 724, 5),
            )
        val OUTLINES_OF_SOURCE =
            listOf(
                listOf(3, 0, 541, 656, 2),
                listOf(45, -224, 492, 498, 3),
                listOf(32, -12, 594, 668, 3),
                listOf(45, -12, 458, 735, 3),
                listOf(45, 0, 633, 668, 1),
                listOf(35, -12, 790, 668, 5),
            )
    }
}
