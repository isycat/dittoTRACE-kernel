package dittotrace.board.project

import dittotrace.board.BoardShape
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.files.readBoard
import dittotrace.files.Json
import dittotrace.geometry.Point
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

private fun settings(defaults: String) = Json.parse("""{"board": {"design_settings": {"defaults": {$defaults}}}}""") as Json.Object

class BoardDefaultsReaderTest {
    @Test
    fun linesAndTextsAreReadByTheirLayers() {
        val read = BoardDefaults.of(
            settings(
                """"silk_line_width": 0.13, "silk_text_size_h": 0.8, "silk_text_size_v": 0.9, "silk_text_italic": true, "other_line_width": 0.3""",
            ),
        )
        assertEquals(130_000, read.line(Layer.BACK_SILK))
        assertEquals(300_000, read.line(Layer.DRAWINGS))
        assertEquals(NewText(Point(800_000, 900_000), 100_000, isItalic = true), read.text(Layer.FRONT_SILK))
        assertEquals(Point(1_500_000, 1_500_000), read.text(Layer.FRONT_COPPER).size)
        assertEquals(50_000, read.line(Layer.EDGE_CUTS))
    }

    @Test
    fun whatCannotBeIsAsUsual() {
        val odd = """"silk_line_width": 101, "fab_text_size_h": 0, "dimension_units": 9, "dimensions": {"text_position": 7}"""
        assertEquals(BoardDefaults(), BoardDefaults.of(settings(odd)))
    }

    @Test
    fun onlyWhatChangedIsWritten() {
        val before = settings(""""silk_line_width": 101, "dimensions": {"arrow_length": 1300000}, "zones": {"min_clearance": 0.4}""")
        val read = BoardDefaults.of(before)
        assertSame(before, read.putInto(before))
        val dimensions = read.dimensions.copy(unit = Dimension.Unit.AUTOMATIC, precision = Dimension.Precision.X_X, extensionOffset = 0)
        val changed = read.copy(
            lines = read.lines + (LayerClass.EDGES to 100_000),
            dimensions = dimensions,
            restyled = setOf(Restyled.TEXTS, Restyled.BARCODES),
        )
        val after = changed.putInto(before)
        assertEquals(changed, BoardDefaults.of(after))
        val expected = settings(
            """"silk_line_width": 101, "board_outline_line_width": 0.1, "dimension_precision": 1, "zones": {"min_clearance": 0.4},
            "dimensions": {"arrow_length": 1300000, "extension_offset": 0},
            "apply_defaults_to_fp_text": true, "apply_defaults_to_fp_barcodes": true""",
        )
        assertEquals(expected, after)
    }

    @Test
    fun footprintsTakeOverWhatTheBoardAsksFor() {
        val part = part()
        assertSame(part, part.styledBy(BoardDefaults()))
        val lines = part.styledBy(BoardDefaults(restyled = setOf(Restyled.SHAPES)))
        assertEquals(part.fields, lines.fields)
        assertEquals(listOf(100_000, 900_000), lines.widths())
        val fields = part.styledBy(BoardDefaults(restyled = setOf(Restyled.FIELDS)))
        assertEquals(part.widths(), fields.widths())
        val name = fields.fields.first().text
        assertEquals(100_000, name.content.format.thickness)
        assertEquals(Point(1_000_000, 1_000_000), name.content.format.size)
        assertEquals(part.fields.first().text.at, name.at)
    }

    private fun Footprint.widths() = drawings.filterIsInstance<BoardShape>().map { it.graphic.stroke.width }

    /** A part with a wide line on its print and one on its copper. */
    private fun part(): Footprint {
        fun line(layer: String) = """(fp_line (start 0 0) (end 5 0) (stroke (width 0.9) (type solid)) (layer "$layer"))"""
        val font = "(effects (font (size 2 2) (thickness 0.5)))"
        val board = """(kicad_pcb (version 20241229) (generator "t") (layers (0 "F.Cu" signal) (2 "B.Cu" signal) (5 "F.SilkS" user))
            (footprint "a:b" (layer "F.Cu") (at 0 0) (property "Reference" "R1" (at 0 -2 0) (layer "F.SilkS") $font)
            ${line("F.SilkS")} ${line("F.Cu")}))"""
        return readBoard(board.encodeToByteArray()).value.all<Footprint>().single()
    }
}
