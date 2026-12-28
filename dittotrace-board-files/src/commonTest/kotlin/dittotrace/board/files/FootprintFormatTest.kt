package dittotrace.board.files

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.drawing.Figure
import dittotrace.drawing.box
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Footprint files for each version of KiCad. All files here were opened with that version of `kicad-cli` too. */
class FootprintFormatTest {
    private fun file(content: String, attributes: String = "smd") = """(kicad_footprint_lib (version 20261031) (generator "x")
        (footprint "part" (layer "F.Cu") (attr $attributes) $content))"""

    private fun footprint(text: String): Footprint = readFootprint(text.encodeToByteArray()).value

    private fun lossOf(content: String, format: FootprintFormat, attributes: String = "smd") =
        footprint(file(content, attributes)).limitedTo(format).lost

    private fun written(footprint: Footprint, format: FootprintFormat) = writeFootprint(footprint, format).decodeToString()

    /** Checks that [part] is the same after it was saved as [format] and opened. */
    private fun assertKept(part: Footprint, format: FootprintFormat) {
        val opened = readFootprint(writeFootprint(part, format)).value
        assertEquals(written(part, FootprintFormat.KICAD_11), written(opened, FootprintFormat.KICAD_11))
    }

    private val pad = """(pad "1" smd rect (at 0 0) (size 1 1) (layers "F.Cu" "F.Mask") (uuid "00000000-0000-4000-8000-00000000000a")"""
    private val stroke = "(stroke (width 0.1) (type solid))"

    @Test
    fun oldFilesWithoutAVersionSayHowTheyAreMounted() {
        val old = footprint("""(module HOLE (layer F.Cu) (tedit 0) (pad 1 thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers *.Cu)))""")
        assertEquals(Footprint.Mounting.THROUGH_HOLE, old.mounting)
        val marked = footprint("""(module CHIP (layer F.Cu) (tedit 0) (attr smd) (pad 1 smd rect (at 0 0) (size 2 2) (layers F.Cu)))""")
        assertEquals(Footprint.Mounting.SURFACE, marked.mounting)
    }

    @Test
    fun eachVersionHasItsOwnFrame() {
        val part = footprint(file("$pad)"))
        assertTrue(written(part, FootprintFormat.KICAD_9).startsWith("(footprint \"part\"\n\t(version 20241229)"))
        assertTrue(written(part, FootprintFormat.KICAD_10).startsWith("(footprint \"part\"\n\t(version 20260206)"))
        assertTrue(written(part, FootprintFormat.KICAD_11).startsWith("(kicad_footprint_lib\n\t(version 20261031)"))
    }

    @Test
    fun whatAllVersionsKnowIsKept() {
        for (name in listOf("libraries/Resistor_SMD.pretty/R_0402_1005Metric", "pcbnew/issue24045/QFN-24_L4.0-W4.0-P0.50-BL-EP2.6")) {
            val part = kicadFootprint(name)
            for (format in FootprintFormat.entries) {
                assertEquals(emptySet(), part.limitedTo(format).lost)
                assertKept(part, format)
            }
        }
    }

    @Test
    fun anEllipseIsDrawnAsAPolygon() {
        val part = footprint(
            file(
                """(fp_ellipse (center 0 0) (major_radius 3) (minor_radius 1) (rotation_angle 0) $stroke (fill no) (layer "F.SilkS"))
                (fp_ellipse_arc (center 5 0) (major_radius 3) (minor_radius 1) (rotation_angle 0) (start_angle 0) (end_angle 90) $stroke
                (layer "F.Fab"))""",
            ),
        )
        val older = part.limitedTo(FootprintFormat.KICAD_10)
        assertEquals(setOf(FormatLoss.SHAPES), older.lost)
        val shapes = older.footprint.drawings.filterIsInstance<BoardShape>()
        val closed = shapes.single { it.layer == (part.drawings.first() as BoardShape).layer }
        assertTrue(closed.figure is Figure.Polygon)
        assertEquals(part.drawings.first().id, closed.id)
        val parts = shapes - closed
        assertTrue(parts.size > 2 && parts.all { it.figure is Figure.Segment })
        assertEquals(shapes.size, shapes.map { it.id }.toSet().size)
        assertEquals(older.footprint, part.limitedTo(FootprintFormat.KICAD_10).footprint)
    }

    @Test
    fun lineEndingsAreDrawnBesideTheLine() {
        val line = """(fp_line (start 0 5) (end 5 5) $stroke (end_shape arrow (length 1) (width 1)) (layer "F.SilkS"))"""
        val older = footprint(file(line)).limitedTo(FootprintFormat.KICAD_10)
        assertEquals(setOf(FormatLoss.LINE_ENDINGS), older.lost)
        val (body, arrow) = older.footprint.drawings.map { (it as BoardShape).graphic }
        assertEquals(Figure.Segment(Point(0, 5 * MM), Point(4 * MM, 5 * MM)), body.figure)
        assertEquals(0, arrow.stroke.width)
        assertEquals(Point(5 * MM, 5 * MM), arrow.figure.box().run { Point(right, center.y) })
        assertFalse("end_shape" in written(footprint(file(line)), FootprintFormat.KICAD_10))
    }

    @Test
    fun padsBesideThePartKeepTheirCopper() {
        val beside = """(pad "2" non_component rect (at 2 0) (size 1 1) (layers "F.Cu" "F.Mask"))"""
        val older = footprint(file(beside)).limitedTo(FootprintFormat.KICAD_10)
        assertEquals(setOf(FormatLoss.PADS_BESIDE_THE_PART), older.lost)
        assertEquals(Pad.Kind.EDGE_CONNECTOR, older.footprint.pads.single().kind)
    }

    @Test
    fun eachVersionTellsWhatItCannotHold() {
        val jumper = "(duplicate_pad_numbers_are_jumpers yes) $pad)"
        assertEquals(emptySet(), lossOf(jumper, FootprintFormat.KICAD_10))
        assertEquals(setOf(FormatLoss.JUMPERS), lossOf(jumper, FootprintFormat.KICAD_9))
        val point = """(point (at 1 1) (size 1) (layer "F.Fab"))"""
        assertEquals(emptySet(), lossOf(point, FootprintFormat.KICAD_10))
        assertEquals(setOf(FormatLoss.POINTS), lossOf(point, FootprintFormat.KICAD_9))
        assertEquals(setOf(FormatLoss.HEIGHT), lossOf("(height 1.5)", FootprintFormat.KICAD_10))
        assertEquals(setOf(FormatLoss.SIMULATION_SETTINGS), lossOf("", FootprintFormat.KICAD_10, "smd exclude_from_sim"))
        val code = """(barcode (at 0 0 0) (layer "F.SilkS") (size 5 5) (text "hi") (text_height 1) (type qr) (ecc_level L))"""
        assertEquals(emptySet(), lossOf(code, FootprintFormat.KICAD_10))
        assertEquals(setOf(FormatLoss.BARCODES), lossOf(code, FootprintFormat.KICAD_9))
        assertTrue(footprint(file(code)).limitedTo(FootprintFormat.KICAD_9).footprint.drawings.all { it is BoardShape })
    }

    @Test
    fun kiCad9SaysOnWhichSidesAPadIsCovered() {
        val part = footprint(file("$pad (tenting (front yes) (back no)))"))
        assertTrue("(tenting front)" in written(part, FootprintFormat.KICAD_9))
        assertFalse("(tenting front)" in written(part, FootprintFormat.KICAD_10))
        assertKept(part, FootprintFormat.KICAD_10)
    }

    @Test
    fun arcsOfZonesStayArcs() {
        val zone = """(zone (net 0) (net_name "") (layer "F.Cu") (hatch edge 0.5) (connect_pads (clearance 0)) (min_thickness 0.25)
            (keepout (tracks not_allowed) (vias not_allowed) (pads allowed) (copperpour not_allowed) (footprints allowed))
            (fill (thermal_gap 0.5) (thermal_bridge_width 0.5))
            (polygon (pts (xy 0 0) (arc (start 4 0) (mid 5 1) (end 4 2)) (xy 0 2))))"""
        val part = footprint(file(zone))
        assertTrue("(arc" in written(part, FootprintFormat.KICAD_11))
        assertKept(part, FootprintFormat.KICAD_11)
    }
}
