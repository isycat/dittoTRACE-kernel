package dittotrace.schematic.view

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.extentOf
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.outlinefont.FontFace
import dittotrace.outlinefont.FontLibrary
import dittotrace.schematic.Label
import dittotrace.schematic.Note
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetFile
import dittotrace.schematic.TopSheet
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OutlineTextTest {
    private val fonts = FontLibrary(FontFace.read(kicadFile("qa/resources/fonts/NotoSans-Regular.ttf")))
    private val strokes = TextFormat(Point(10_000, 10_000))
    private val outlines = strokes.copy(face = "Noto Sans")

    private fun viewOf(item: SchematicItem): SheetView {
        val file = SheetFile(Uuid.random(), items = Table.of(listOf(item)))
        val schematic = Schematic(mapOf("a.kicad_sch" to file), listOf(TopSheet(file.id, "a.kicad_sch", "Root", "1")))
        return SheetView(schematic.hierarchy.places.first().path, NoSurroundings, fonts = fonts).also { it.update(schematic) }
    }

    private fun boxOf(item: SchematicItem): Box = viewOf(item).let { it.box(it.file.items.handles.first()) }

    private fun widthOf(text: String, format: TextFormat) =
        format.font(fonts).extentOf(text, format.size, format.penWidth(), isBold = false, isItalic = false).x

    @Test
    fun boxesOfTextsAreAsWideAsTheTexts() {
        for (format in listOf(strokes, outlines)) {
            for (text in listOf("A", "ABC", "TEST", "Hello World", "1234567890", "WWWWW", "iiiii")) {
                val width = boxOf(Note(Uuid.random(), StyledText(text, format), Point.ZERO)).width
                assertTrue(width in widthOf(text, format) * 7 / 10..widthOf(text, format) * 13L / 10, "$text in ${format.face}")
            }
        }
        assertTrue(widthOf("iiiii", outlines) < widthOf("WWWWW", outlines) / 2)
    }

    @Test
    fun labelsReachAroundTheirTexts() {
        for (format in listOf(strokes, outlines)) {
            for (kind in listOf(Label.Kind.LOCAL, Label.Kind.GLOBAL, Label.Kind.HIERARCHICAL)) {
                val text = "TEST_LABEL"
                val width = boxOf(Label(Uuid.random(), kind, StyledText(text, format), Point.ZERO)).width
                assertTrue(width in widthOf(text, format)..widthOf(text, format) * 3L, "$kind in ${format.face}")
            }
        }
    }

    @Test
    fun notesWithOutlinesAreDrawnHigher() {
        fun placeOf(format: TextFormat): Point {
            val view = viewOf(Note(Uuid.random(), StyledText("Line 1\nLine 2\nLine 3", format), Point.ZERO))
            return view.drawn(view.file.items.handles.first()).filterIsInstance<Drawn.Text>().single().at
        }
        assertEquals(Point(0, -2500), placeOf(strokes))
        assertTrue(placeOf(outlines).y < -2500)
        assertEquals(0, placeOf(outlines).x)
    }
}
