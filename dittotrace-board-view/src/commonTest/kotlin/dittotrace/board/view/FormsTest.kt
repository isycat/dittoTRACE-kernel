package dittotrace.board.view

import dittotrace.board.BoardPicture
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.ItemKey
import dittotrace.board.files.readBoard
import dittotrace.board.rescaled
import dittotrace.board.rotated
import dittotrace.drawing.Figure
import dittotrace.drawing.FontSource
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.model.Layer
import dittotrace.testkit.kicadFile
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FormsTest {
    private fun boxForm(
        text: String,
        angle: Int = 0,
        margin: Double = 1.0,
        outline: String = "(start 0 0) (end 20 5)",
        more: String = "",
    ) = (
        view(
            "(gr_text_box \"$text\" $outline (margins $margin $margin $margin $margin) (angle $angle) (layer \"F.SilkS\") $more" +
                " (effects (font (size 1 1) (thickness 0.15)) (justify left top)) (border no))",
        ).board.all<BoardTextBox>().single()
        ).let { TextBoxForm(it, it.content.text, FontSource.NONE) }

    @Test
    fun aTextBoxNeedsRoomForItsLinesOnly() {
        val short = boxForm("Hello World").leastSize
        assertEquals(0, short.x)
        assertTrue(short.y > MM)
        assertTrue(boxForm("Hello World\\nSecond Line\\nThird Line").leastSize.y > short.y)
        assertTrue(boxForm("A", margin = 1.0).leastSize.y > boxForm("A", margin = 0.0).leastSize.y)
        assertEquals(Point.ZERO, boxForm("").leastSize)
        assertEquals(0, boxForm("This is a very long line of text that should exceed the box width").leastSize.x)
    }

    @Test
    fun aTurnedTextBoxNeedsWidth() {
        val turned = boxForm("Wide Text", angle = 90).leastSize
        assertTrue(turned.x > 0)
        assertEquals(0, turned.y)
    }

    private fun BoardTextBox.turned(center: Point, angle: Double) = rotated(center, Angle(angle)) as BoardTextBox

    private fun cornersOf(box: BoardTextBox) = TextBoxForm(box, box.content.text, FontSource.NONE).corners

    @Test
    fun threeTurnsByThirtyDegreesPutATextBoxUpright() {
        val turned = (1..3).fold(boxForm("text").source) { box, _ -> box.turned(Point.ZERO, 30.0) }
        assertEquals(90.0, turned.content.format.angle.degrees, 1e-6)
        val area = cornersOf(turned).fold(Box.EMPTY) { box, p -> box.merged(p) }
        assertTrue(abs(area.width - 5L * MM) <= 1 && abs(area.height - 20L * MM) <= 1, "$area")
    }

    @Test
    fun aTextBoxTurnedBackIsAsBefore() {
        val box = boxForm("text").source
        assertEquals(box, (1..4).fold(box) { turned, _ -> turned.turned(Point(7 * MM, 11 * MM), 90.0) })
        val tilted = box.turned(Point.ZERO, 30.0)
        assertTrue(cornersOf(tilted).toSet().size == 4 && tilted.outline is Figure.Rectangle)
    }

    @Test
    fun theBoxOfATextBoxHoldsItsCorners() {
        for (angle in listOf(0, 30, 45, 90)) {
            val form = boxForm("", angle, outline = if (angle % 90 == 0) "(start 0 0) (end 40 8)" else TILTED)
            assertTrue(form.corners.size == 4 && form.corners.all { it in form.box }, "$angle")
        }
    }

    @Test
    fun aTextBoxCutOutWithoutTextIsTheBox() {
        val form = boxForm("", outline = "(start 10 10) (end 30 15)", more = "(knockout yes)")
        val area = PolygonSet().also { form.addTextTo(it, 0, FINE_ERROR, ErrorSide.INSIDE) }
        assertEquals(1, area.polygons.size)
        assertEquals(Box(10 * MM, 10 * MM, 30 * MM, 15 * MM), area.box)
    }

    @Test
    fun zeroesOfWholeMeasuresAreNotDropped() {
        fun value(length: Double, precision: Int, units: Int = 2, dropsZeroes: Boolean = true): String {
            val zeroes = if (dropsZeroes) "yes" else "no"
            val board = board(
                "(dimension (type aligned) (layer \"Dwgs.User\") (pts (xy 0 0) (xy $length 0)) (height 5)" +
                    " (format (units $units) (units_format 0) (precision $precision) (suppress_zeroes $zeroes))" +
                    " (style (thickness 0.1) (arrow_length 1) (text_position_mode 0) (extension_height 0.5) (extension_offset 0)))",
            )
            return DimensionForm(board.all<Dimension>().single(), Dimension.Unit.MILLIMETRE, FontSource.NONE) {
                it
            }.valueText()
        }
        for (precision in listOf(
            0,
            3,
        )) {
            for (length in listOf(0, 10, 100, 1000)) assertEquals("$length", value(length.toDouble(), precision))
        }
        assertEquals("10.25", value(10.25, 3))
        assertEquals("10.250", value(10.25, 3, dropsZeroes = false))
        assertEquals("10", value(0.254, 7, units = 1))
    }

    @Test
    fun cellsAreInTheBoxOfTheirTable() {
        val view = view(TABLE)
        view.forEach { item ->
            val table = (item as? DrawnItem)?.form as? TableForm ?: return@forEach
            assertEquals(4, table.cells.size)
            assertTrue(table.cells.all { it.box in table.box })
        }
        assertTrue(view.board.all<GeneratedTable>().isEmpty())
    }

    @Test
    fun courtyardsCloseInAnyOrderOfTheirLines() {
        val lines = COURTYARD.trim().lines()
        val orders = lines.indices.map { lines.drop(it) + lines.take(it) } + List(64) { lines.shuffled(Random(it)) }
        for ((i, order) in orders.withIndex()) {
            val courtyard = formOf(footprint("U1", "", order.joinToString("\n") { courtyardLine(it) })).backCourtyard
            assertTrue(courtyard.faults.isEmpty(), "order $i")
            assertEquals(1, courtyard.area.polygons.size, "order $i")
        }
    }

    @Test
    fun courtyardAndHullMoveWithTheFootprint() {
        val courtyard = "(fp_poly (pts (xy 0 0) (xy 2 0) (xy 2 1) (xy 0 1))" +
            " (stroke (width 0.05) (type solid)) (fill no) (layer \"F.CrtYd\"))"
        fun at(place: String) = formOf("(footprint \"L:F\" (layer \"F.Cu\") (at $place) $courtyard)")
        val still = at("0 0")
        assertNear(Box(0, 0, 2 * MM, MM), still.frontCourtyard.area.box)
        assertTrue(still.backCourtyard.area.isEmpty())
        assertNear(Box(5 * MM, 0, 7 * MM, MM), at("5 0").frontCourtyard.area.box)
        assertNear(Box(0, -2 * MM, MM, 0), at("0 0 90").frontCourtyard.area.box)
        val shift = at("5 0").hull().box
        assertEquals(still.hull().box.left + 5 * MM, shift.left)
        assertEquals(still.hull().box.width, shift.width)
    }

    @Test
    fun hatchingLeavesTheCourtyardAlone() {
        val courtyard = "(fp_rect (start -5 -5) (end 5 5) (stroke (width 0.1) (type solid)) (fill no) (layer \"F.CrtYd\"))"
        for (fill in listOf("hatch", "cross_hatch")) {
            val square = "(gr_rect (start -20 -20) (end 20 20) (stroke (width 0.2) (type solid)) (fill $fill) (layer \"Cmts.User\"))"
            fun area(items: String) =
                PolygonSet().also { view(items)[ItemKey(0)]!!.addTo(it, Layer.COMMENTS, 0, FINE_ERROR, ErrorSide.INSIDE) }
            assertTrue(area(square).polygons.size > 4)
            assertEquals(area(square).area, area(square + footprint("U1", "", courtyard)).area)
        }
    }

    @Test
    fun aTurnedTextBoxCoversWhereItIs() {
        val form = boxForm("", angle = 30, outline = TILTED, more = "(knockout yes)")
        val area = PolygonSet().also { form.addTextTo(it, 0, FINE_ERROR, ErrorSide.INSIDE) }
        assertEquals(form.corners.minOf { it.y }, area.box.top)
        assertEquals(form.corners.maxOf { it.x }, area.box.right)
    }

    @Test
    fun linesOfDimensionsHaveTheirWidth() {
        val item = view(
            "(dimension (type leader) (layer \"Dwgs.User\") (pts (xy 0 0) (xy 10 0)) (gr_text \"\" (at 20 0 0) (layer \"Dwgs.User\")" +
                " (effects (font (size 1 1) (thickness 0.15)))) (format (units 2) (units_format 0) (precision 2) (override_value \"\"))" +
                " (style (thickness 1) (arrow_length 1) (text_position_mode 0) (text_frame 0) (extension_offset 0)))",
        )[ItemKey(0)]!!
        assertTrue(item.shape(Layer.DRAWINGS)!!.collides(Point(5 * MM, 400_000), 0))
    }

    @Test
    fun shapesOnTheCourtyardAreHatchedAroundCourtyards() {
        val courtyard = "(fp_rect (start -5 -5) (end 5 5) (stroke (width 0.1) (type solid)) (fill no) (layer \"F.CrtYd\"))"
        fun hatched(layer: String, others: String): Double {
            val square = "(gr_rect (start -20 -20) (end 20 20) (stroke (width 0.2) (type solid)) (fill hatch) (layer \"$layer\"))"
            return view(square + others).hatching(ItemKey(0))!!.area.area
        }
        val part = footprint("U1", "", courtyard)
        assertEquals(hatched("Cmts.User", ""), hatched("Cmts.User", part))
        assertTrue(hatched("F.CrtYd", "") - hatched("F.CrtYd", part) > 10.0 * MM * MM)
    }

    @Test
    fun theBoxOfAPictureTurnsWithIt() {
        val picture = readBoard(kicadFile("qa/data/pcbnew/reference_images_load_save.kicad_pcb")).value.all<BoardPicture>().first()
        fun box(angle: Double) = PictureForm(picture.rotated(picture.at, Angle(angle)) as BoardPicture).box
        val (width, height) = box(0.0).let { it.width to it.height }
        assertEquals((width + height) * sqrt(0.5), box(45.0).width.toDouble(), 2.0)
        assertEquals((width + height) * sqrt(0.5), box(45.0).height.toDouble(), 2.0)
        assertEquals(height to width, box(90.0).let { it.width to it.height })
        assertEquals(box(0.0), box(360.0))
    }

    @Test
    fun padsGrowAlongTheAxesOfTheirFootprint() {
        fun pad(angle: Int, scale: Double): Point {
            val text = "(pad \"1\" smd rect (at 0 0 $angle) (size 1 0.5) (layers \"F.Cu\"))"
            val part = board(footprint("U1", "", text)).all<Footprint>().single().rescaled(Point.ZERO, scale, 1.0)
            val box = checkNotNull(BoardView(texts(board("").edited { add(part) }))[ItemKey(0)] as FootprintItem).parts
                .single { it is PadItem }.box
            return Point(box.width.toInt(), box.height.toInt())
        }
        assertEquals(Point(2 * MM, MM / 2), pad(0, 2.0))
        assertEquals(Point(MM, MM), pad(90, 2.0))
    }

    @Test
    fun hatchingOfZonesInFootprintsIsWhereTheyAre() {
        val board = readBoard(kicadFile("qa/data/pcbnew/issue24735/issue24735.kicad_pcb")).value
        var count = 0
        BoardView(texts(board)).forEach { footprint ->
            for (zone in (footprint as? FootprintItem)?.parts.orEmpty().filterIsInstance<ZoneItem>()) {
                assertTrue(footprint.box.intersects(zone.box))
                assertTrue(zone.hatchLines.all { it.a in zone.box && it.b in zone.box })
                count += zone.hatchLines.size
            }
        }
        assertTrue(count > 0)
    }

    @Test
    fun outlinesThatCrossAreFound() {
        val bow = listOf("0 0 10 10", "10 10 10 0", "10 0 0 10", "0 10 0 0").joinToString("") { sides ->
            sides.split(' ').map(String::toDouble).let { (a, b, c, d) -> line("Edge.Cuts", a, b, c, d) }
        }
        val outline = BoardOutline.of(board(bow))
        assertEquals(listOf(OutlineFault.Kind.CROSSING), outline.faults.map { it.kind }.distinct())
        assertEquals(Point(5 * MM, 5 * MM), outline.faults.first().at)
    }

    private fun formOf(footprint: String): FootprintForm = board(footprint).let { FootprintForm(it.all<Footprint>().single(), texts(it)) }

    private fun assertNear(expected: Box, actual: Box) {
        val off = listOf(
            expected.left - actual.left,
            expected.top - actual.top,
            expected.right - actual.right,
            expected.bottom - actual.bottom,
        )
        assertTrue(off.all { abs(it) <= FIVE_MICRONS }, "$expected $actual")
    }

    private fun courtyardLine(numbers: String): String {
        val n = numbers.trim().split(' ')
        val points = if (n.size ==
            4
        ) {
            "(start ${n[0]} ${n[1]}) (end ${n[2]} ${n[3]})"
        } else {
            "(start ${n[0]} ${n[1]}) (mid ${n[2]} ${n[3]}) (end ${n[4]} ${n[5]})"
        }
        return "(fp_${if (n.size == 4) "line" else "arc"} $points (stroke (width 0.05) (type solid)) (layer \"B.CrtYd\"))"
    }

    private companion object {
        const val FIVE_MICRONS = 5000
        const val TILTED = "(pts (xy 0 0) (xy 20 -10) (xy 24 -2) (xy 4 8))"
        const val TABLE = """(table (column_count 2) (layer "F.SilkS") (border (external yes) (header no) (stroke (width 0.1) (type solid)))
            (separators (rows yes) (cols yes) (stroke (width 0.1) (type solid))) (column_widths 10 30) (row_heights 4 12) (cells
            (table_cell "A1" (start 0 0) (end 10 4) (margins 1 1 1 1) (span 1 1) (layer "F.SilkS") (effects (font (size 1 1))))
            (table_cell "B1" (start 10 0) (end 40 4) (margins 1 1 1 1) (span 1 1) (layer "F.SilkS") (effects (font (size 1 1))))
            (table_cell "A2" (start 0 4) (end 10 16) (margins 1 1 1 1) (span 1 1) (layer "F.SilkS") (effects (font (size 1 1))))
            (table_cell "B2" (start 10 4) (end 40 16) (margins 1 1 1 1) (span 1 1) (layer "F.SilkS") (effects (font (size 1 1))))))"""
        const val COURTYARD = """-6.025 -1.5 -6.025 1.5
            -5.502647 -2.214616 -5.5 -2.225
            -5.502647 2.214616 -5.5 2.225
            -5.5 -5.25 -5.5 -2.225
            -5.5 5.25 -5.5 2.225
            -5.25 -5.5 5.25 -5.5
            -5.25 5.5 5.25 5.5
            5.5 -5.25 5.5 -2.221321
            5.5 -2.221321 5.502647 -2.214616
            5.5 5.25 5.5 2.225
            5.502647 2.214616 5.5 2.225
            6.025 1.5 6.025 -1.5
            -6.025 -1.5 -5.880489 -1.942586 -5.502647 -2.214616
            -5.502647 2.214616 -5.88049 1.942586 -6.025 1.5
            -5.5 -5.25 -5.426777 -5.426777 -5.25 -5.5
            -5.25 5.5 -5.426777 5.426777 -5.5 5.25
            5.25 -5.5 5.426777 -5.426777 5.5 -5.25
            5.5 5.25 5.426777 5.426777 5.25 5.5
            5.502647 -2.214616 5.880489 -1.942586 6.025 -1.5
            6.025 1.5 5.88049 1.942586 5.502647 2.214616"""
    }
}
