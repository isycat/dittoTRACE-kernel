package dittotrace.board.files

import dittotrace.barcode.Redundancy
import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.Drill
import dittotrace.board.ExtrudedModel
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Group
import dittotrace.board.ModelPlace
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.ReferencePoint
import dittotrace.board.TableBody
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Vector
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.board.placed
import dittotrace.board.rotated
import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.syntax.SyntaxError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What items are after they have been saved and read again. */
class SaveItemsTest {
    private val silk = Stroke(150_000, LineStyle.SOLID)

    private fun shape(figure: Figure, stroke: Stroke = silk, layer: Layer = Layer.FRONT_SILK) =
        BoardShape(Uuid.random(), Graphic(figure, stroke), layer)

    private fun segment(start: Point, end: Point) = shape(Figure.Segment(start, end))

    private fun text(value: String, layer: Layer = Layer.FRONT_SILK, thickness: Int = 150_000) = BoardText(
        Uuid.random(),
        StyledText(value, TextFormat(Point(MM, MM), thickness = thickness, isKeptUpright = true)),
        Point.ZERO,
        layer,
    )

    private fun footprint(transform: Transform = Transform()) = Footprint(
        Uuid.random(),
        LibraryId("", "part"),
        Layer.FRONT_COPPER,
        transform,
        fields = listOf(
            FootprintField(FootprintField.REFERENCE, text("U1")),
            FootprintField(FootprintField.VALUE, text("value", Layer.FRONT_FABRICATION)),
            FootprintField(FootprintField.DATASHEET, text("", Layer.FRONT_FABRICATION), isVisible = false),
            FootprintField(FootprintField.DESCRIPTION, text("", Layer.FRONT_FABRICATION), isVisible = false),
        ),
        mounting = Footprint.Mounting.SURFACE,
    )

    private fun checkKept(vararg items: BoardItem) = items.associateBy { it.id }.let { expected ->
        val again = saved(boardOf(*items)).items.items.associateBy { it.id }
        assertEquals(expected.keys, again.keys)
        for ((id, item) in expected) assertEquals(item, again[id])
    }

    @Test
    fun ellipses() {
        val whole = Figure.Ellipse(Point(100_000, 200_000), 50_000, 30_000, Angle(30.0))
        val arc = Figure.Ellipse(Point.ZERO, 40_000, 25_000, Angle(45.0), Angle(20.0), Angle(160.0))
        checkKept(
            shape(whole),
            shape(arc),
            shape(whole, Stroke(250, LineStyle.DASH)).let { it.copy(graphic = it.graphic.copy(fill = Fill(Fill.Kind.OUTLINE))) },
            shape(whole).copy(isLocked = true),
            shape(whole.copy(rotation = Angle(-60.0))),
            shape(arc.copy(endAngle = arc.startAngle)),
            shape(whole.copy(majorRadius = 1, minorRadius = 1)),
            shape(whole.copy(majorRadius = 500 * MM, minorRadius = 300 * MM)),
            shape(arc.copy(startAngle = Angle(300.0), endAngle = Angle(420.0))),
            shape(arc.copy(startAngle = Angle(-45.0), endAngle = Angle(45.0))),
            shape(whole, layer = Layer.EDGE_CUTS),
            shape(whole, layer = Layer.BACK_COPPER),
        )
        val drawings = listOf(shape(whole), shape(arc))
        assertEquals(drawings.toSet(), saved(footprint().copy(drawings = drawings)).drawings.toSet())
    }

    @Test
    fun lineEndings() {
        val square = LineEnding(LineEnding.Style.SQUARE, 300_000, 200_000, Stroke(50_000))
        val open = LineEnding(LineEnding.Style.ARROW_OPEN, 500_000, 400_000, Stroke(100_000))
        for ((start, end) in listOf(square to open, square.copy(width = 300_000, stroke = Stroke()) to LineEnding.NONE)) {
            val line = segment(Point.ZERO, Point(MM, 0)).let { it.copy(graphic = it.graphic.copy(startEnding = start, endEnding = end)) }
            val graphic = (saved(footprint().copy(drawings = listOf(line))).drawings.single() as BoardShape).graphic
            for ((expected, actual) in listOf(start to graphic.startEnding, end to graphic.endEnding)) {
                assertEquals(expected.style, actual.style)
                assertEquals(expected.length to expected.width, actual.length to actual.width)
                assertEquals(expected.stroke.width, actual.stroke.width)
            }
        }
    }

    @Test
    fun barcodes() {
        val barcode = Barcode(
            Uuid.random(),
            Point(MM, 2 * MM),
            Layer.FRONT_SILK,
            "12345",
            size = Point(3 * MM, 3 * MM),
            redundancy = Redundancy.MEDIUM,
        )
        checkKept(barcode)
        assertEquals(listOf(barcode), saved(footprint().copy(drawings = listOf(barcode))).drawings)
    }

    /** The places of what is in a footprint do not wander off however it is turned and scaled. */
    @Test
    fun partsOfTurnedFootprints() {
        val curve = Figure.Bezier(Point(0, 0), Point(100_000, 300_000), Point(500_001, 0), Point(MM, 700_003))
        val shape = PadShape(
            PadShape.Kind.CUSTOM,
            Point(500_000, 400_000),
            offset = Point(100_001, 50_003),
            primitives = listOf(PadPrimitive(curve, 100_000), PadPrimitive(Figure.Circle(Point.ZERO, Point(300_000, 0)), 50_000)),
        )
        val pad = Pad(
            Uuid.random(),
            "1",
            Pad.Kind.SURFACE,
            Point(1_234_567, -2_345_678),
            PadStack(shape),
            LayerSet.of(Layer.FRONT_COPPER) + Layer.FRONT_MASK,
            Angle(33.0),
        )
        val trapezoid = PadShape(PadShape.Kind.TRAPEZOID, Point(MM, 2 * MM), delta = Point(0, 300_000))
        val pads = listOf(pad, pad.copy(id = Uuid.random(), number = "2", stack = PadStack(trapezoid)))
        val at = Point(1_234_567, 7_654_321)
        val frame = Figure.Rectangle(at, at + Point(4 * MM, 2 * MM))
        val turned = text("turned").let {
            it.copy(at = at, content = it.content.copy(format = it.content.format.copy(angle = Angle(45.0), isKeptUpright = false)))
        }
        val box = BoardTextBox(Uuid.random(), turned.content, frame, Margins(1, 2, 3, 4), Layer.FRONT_SILK, border = silk)
        val cell = box.copy(id = Uuid.random(), border = Stroke(-1, LineStyle.SOLID))
        val cells =
            listOf(cell, cell.copy(id = Uuid.random(), outline = Figure.Rectangle(at + Point(4 * MM, 0), at + Point(5 * MM, 2 * MM))))
        val table = TableBody(listOf(4 * MM, MM), listOf(2 * MM), cells.map(::BoardTableCell), border = silk, separators = silk)
        val drawings = listOf(
            shape(curve),
            shape(Figure.Rectangle(Point.ZERO, Point(MM, 2 * MM))),
            shape(Figure.Circle(Point.ZERO, Point(MM, 0))),
            shape(Figure.Arc.through(Point(MM, 0), Point(0, MM), Point(-MM, 0))),
            shape(Figure.Polygon(Polyline(listOf(at, Point(MM, 0), Point(3 * MM, 7)), closed = true))),
            shape(Figure.Ellipse(at, MM, MM / 2, Angle(30.0))),
            turned,
            box,
            BoardTable(Uuid.random(), table, Layer.FRONT_SILK),
            Uuid.random().let { Dimension(it, Dimension.Aligned(MM), at, Point.ZERO, turned.copy(id = it)) },
            Barcode(Uuid.random(), at, Layer.FRONT_SILK, "code", angle = Angle(30.0)),
        )
        val points = listOf(ReferencePoint(Uuid.random(), at, Layer.FRONT_SILK))
        val transforms = listOf(
            Transform(Point(20 * MM, 30 * MM), Angle(37.0)),
            Transform(Point(MM, 7), Angle(-90.0), 1.7, 1.7),
            Transform(Point(MM, 7), Angle(33.0), 2.0, 1.5),
        )
        for (transform in transforms) {
            val placed = footprint(transform).copy(pads = pads, drawings = drawings, points = points)
            val again = saved(boardOf(placed)).only<Footprint>()
            assertEquals(placed.transform, again.transform)
            assertEquals(placed.pads, again.pads)
            val kept = again.drawings.associateBy { it.id }
            for (drawing in placed.drawings) assertEquals(drawing.placed(transform), kept.getValue(drawing.id).placed(transform))
            assertEquals(placed.points, again.points)
        }
    }

    @Test
    fun turnedRectanglesKeepTheirCorners() {
        val rectangle = shape(Figure.Rectangle(Point(10 * MM, 8 * MM), Point(12 * MM, 9 * MM)))
        fun turned(vararg degrees: Double) =
            degrees.fold(rectangle as BoardItem) { item, angle -> item.rotated(Point(10_500_000, 8 * MM), Angle(angle)) }
        checkKept(turned(30.0))
        checkKept(turned(90.0))
        checkKept(turned(45.0, 45.0, 90.0))
    }

    @Test
    fun tablesInTurnedFootprintsOfOldFiles() {
        val footprints = kicadBoard("embedded_table_rotated_legacy_v10").all<Footprint>()
        val tables = footprints.flatMap { footprint -> footprint.placed.drawings.filterIsInstance<BoardTable>().map { footprint to it } }
        assertEquals(5, tables.size)
        for ((footprint, table) in tables) {
            val middles = table.body.cells.map { it.box.outline.box().center }
            assertEquals(middles.size, middles.distinct().size)
            assertTrue(middles.all { it.distanceTo(footprint.at) < 50 * MM })
        }
    }

    @Test
    fun locksAndAutomaticThicknessOfFields() {
        val user = FootprintField("Label", text("BezelSW0", thickness = 0).copy(isLocked = true))
        val plain = footprint(Transform(Point(20 * MM, 0)))
        val placed = plain.copy(
            fields =
            plain.fields.map { if (it.name == FootprintField.REFERENCE) it.copy(text = it.text.copy(isLocked = true)) else it } + user,
            drawings = listOf(text("fp text").copy(isLocked = true)),
        )
        val again = saved(boardOf(placed)).only<Footprint>()
        assertEquals(placed.fields, again.fields)
        assertEquals(placed.drawings, again.drawings)
    }

    /** Fields of files that say nothing on how they are written have a line width of their own. */
    @Test
    fun fieldsOfOldFiles() {
        val field = kicadBoard("custom_fields").all<Footprint>().first().field("myfield")
        assertEquals(150_000, field?.text?.content?.format?.thickness)
    }

    @Test
    fun constraints() {
        val a = segment(Point.ZERO, Point(10 * MM, 0))
        val b = segment(Point(0, 5 * MM), Point(8 * MM, 6 * MM))

        fun constraint(kind: Constraint.Kind, vararg members: Constraint.Member) = Constraint(Uuid.random(), kind, members.toList())
        val ends = arrayOf(Constraint.Member(a.id, Constraint.Anchor.START), Constraint.Member(a.id, Constraint.Anchor.END))
        val corner = constraint(Constraint.Kind.HORIZONTAL, Constraint.Member(a.id, Constraint.Anchor.VERTEX, 1))
        checkKept(
            a,
            b,
            constraint(Constraint.Kind.PARALLEL, Constraint.Member(a.id), Constraint.Member(b.id)),
            constraint(Constraint.Kind.FIXED_LENGTH, *ends).copy(value = 10.0 * MM, isDriving = false),
            constraint(Constraint.Kind.COINCIDENT, Constraint.Member(a.id, Constraint.Anchor.END), Constraint.Member(Uuid.random())),
            constraint(Constraint.Kind.COINCIDENT, Constraint.Member(b.id, Constraint.Anchor.VERTEX, 7)),
            corner,
        )
        val text = writeBoard(boardOf(a, corner)).decodeToString()
        assertTrue("vertex 1" in text)
        assertEquals(-1, readText(text.replace("vertex 1", "vertex")).only<Constraint>().members.single().index)
        assertFailsWith<SyntaxError> { readText(text.replace("vertex 1", "start 4")) }
        assertFailsWith<SyntaxError> { readText(text.replace("vertex 1", "vertex garbage")) }
    }

    @Test
    fun extrudedModels() {
        val model = ExtrudedModel(
            Uuid.random(),
            2_500_000,
            100_000,
            ExtrudedModel.Outline.OnLayer(Layer.FRONT_COURTYARD),
            ExtrudedModel.Material.METAL,
            Color(0.8, 0.4, 0.0, 0.9),
            ModelPlace(Vector(1.0, -0.5, 0.2), Vector(1.5, 0.8, 2.0), Vector(0.0, 45.0, 90.0)),
            isShown = false,
        )
        for (one in listOf(model, ExtrudedModel(Uuid.random(), MM))) {
            assertEquals(listOf(one), saved(footprint().copy(models = listOf(one))).models)
        }
        assertEquals(emptyList(), saved(footprint()).models)
    }

    @Test
    fun thievingZones() {
        val square = listOf(Point.ZERO, Point(10 * MM, 0), Point(10 * MM, 10 * MM), Point(0, 10 * MM))
        val outline = Polygon(mutableListOf(Polyline(square, closed = true)))
        for (pattern in ZoneStyle.Thieving.Pattern.entries) {
            val thieving = ZoneStyle.Thieving(pattern, 420_000, 1_270_000, 350_000, isStaggered = true, angle = Angle(30.0))
            val style = ZoneStyle(mode = ZoneStyle.Mode.THIEVING, thieving = thieving)
            val again = saved(boardOf(Zone(Uuid.random(), outline, LayerSet.of(Layer.FRONT_COPPER), style = style))).only<Zone>()
            assertEquals(style, again.style)
        }
    }

    private fun zone(fill: String) = """(zone (net 0) (net_name "") (layer "F.Cu") (uuid "${Uuid.random()}") (hatch edge 0.5) $fill
            (polygon (pts (xy 0 0) (xy 5 0) (xy 5 5) (xy 0 5))))"""

    @Test
    fun zonesAsTheFileSays() {
        assertFailsWith<SyntaxError> { readText(boardText(zone("(fill yes (mode thieving))"), version = 20260512)) }
        val broken = readText(boardText(zone("(fill yes (mode thieving) (thieving (type dots) (size -1) (gap 0) (width -5)))")))
        val thieving = broken.only<Zone>().style.thieving
        assertTrue(thieving.size > 0 && thieving.gap > 0 && thieving.lineWidth > 0)

        val plain = readText(
            boardText(zone("(connect_pads (clearance 0.5)) (min_thickness 0.25) (fill yes (thermal_gap 0.5))")),
        ).only<Zone>()
        assertEquals(ZoneJoin.SPOKES, plain.style.padJoin)
        assertEquals(ZoneStyle.Mode.SOLID, plain.style.mode)
        assertEquals(ZoneStyle.Corners.SHARP to 0, plain.style.corners to plain.style.cornerRadius)
        assertFalse(plain.isLocked)
        val round = readText(boardText(zone("(locked yes) (connect_pads yes (clearance 0.5)) (fill yes (smoothing fillet) (radius 1))")))
        val style = round.only<Zone>().style
        assertEquals(ZoneJoin.SOLID, style.padJoin)
        assertEquals(ZoneStyle.Corners.ROUND to MM, style.corners to style.cornerRadius)
        assertTrue(round.only<Zone>().isLocked)
    }

    @Test
    fun brokenDimensionsAreErrors() {
        val dimension = """(dimension (type aligned) (layer "F.SilkS") (gr_text "1 mm" (at broken)))"""
        assertFailsWith<SyntaxError> { readText(boardText(dimension, version = 20240108)) }
    }

    @Test
    fun ownPropertiesOfAllItems() {
        fun own() = mapOf("qa" to Uuid.random().toString())
        val label = text("board text").let { plain ->
            plain.copy(content = plain.content.copy(format = plain.content.format.copy(isKeptUpright = false)), properties = own())
        }
        val placed = footprint(Transform(Point(20 * MM, 0))).let { plain ->
            plain.copy(
                fields = plain.fields.map { it.copy(text = it.text.copy(properties = own())) },
                pads = listOf(
                    Pad(
                        Uuid.random(),
                        "1",
                        Pad.Kind.SURFACE,
                        Point.ZERO,
                        PadStack(PadShape(size = Point(MM, MM))),
                        LayerSet.of(Layer.FRONT_COPPER),
                        properties = own(),
                    ),
                ),
                drawings = listOf(text("fp text").copy(properties = own())),
                properties = own(),
            )
        }
        checkKept(
            TrackSegment(Uuid.random(), Point.ZERO, Point(5 * MM, 0), MM / 4, Layer.FRONT_COPPER, properties = own()),
            TrackArc(Uuid.random(), Point.ZERO, Point(2 * MM, 2 * MM), Point(4 * MM, 0), MM / 4, Layer.FRONT_COPPER, properties = own()),
            Via(
                Uuid.random(),
                Point(9 * MM, 0),
                PadStack(PadShape(size = Point(600_000, 600_000)), Drill(Point(300_000, 300_000))),
                properties = own(),
            ),
            placed,
            segment(Point(0, 10 * MM), Point(10 * MM, 10 * MM)).copy(properties = own()),
            label,
            AlignmentTarget(Uuid.random(), Point(30 * MM, 30 * MM), Layer.EDGE_CUTS, properties = own()),
            Group(Uuid.random(), "", listOf(label.id), properties = own()),
        )
    }

    @Test
    fun footprintsOfLibraries() {
        val resistor = kicadFootprint("libraries/Resistor_SMD.pretty/R_0402_1005Metric")
        val group = Group(Uuid.random(), "", listOf(resistor.pads.first().id))
        val again = saved(resistor.copy(isLocked = true, groups = listOf(group)))
        assertFalse(again.isLocked)
        assertEquals(listOf(group), again.groups)
    }

    @Test
    fun footprintsInFilesHaveNoNets() {
        val placed = kicadBoard("api_kitchen_sink").all<Footprint>().first { part -> part.pads.any { it.net != 0 } }
        assertFalse("(net " in writeFootprint(placed).decodeToString())
    }
}
