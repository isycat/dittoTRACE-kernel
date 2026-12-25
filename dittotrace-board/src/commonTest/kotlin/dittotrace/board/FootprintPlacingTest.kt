package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.covers
import dittotrace.geometry.mirrored
import dittotrace.geometry.normalized
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MM = 1_000_000

class FootprintPlacingTest {
    private val mark = Point(3 * MM, -2 * MM)

    private fun shape(figure: Figure) = BoardShape(Uuid.random(), Graphic(figure, Stroke(MM / 10)), Layer.FRONT_SILK)

    private fun styled(value: String, angle: Angle = Angle.ZERO) =
        StyledText(value, TextFormat(size = Point(MM, MM / 2), thickness = MM / 10, angle = angle, isKeptUpright = false))

    private fun text(value: String, at: Point, angle: Angle = Angle.ZERO) =
        BoardText(Uuid.random(), styled(value, angle), at, Layer.FRONT_SILK)

    private fun textBox(value: String, box: Box, angle: Angle = Angle.ZERO) = BoardTextBox(
        Uuid.random(),
        styled(value, angle),
        Figure.Rectangle(box.origin, box.end),
        Margins(0, 0, 0, 0),
        Layer.FRONT_SILK,
    )

    private fun rectangle(size: Int) = PadShape(PadShape.Kind.RECTANGLE, Point(size, size))

    private fun pad(shape: PadShape, drill: Int = 0, at: Point = mark, angle: Angle = Angle.ZERO) = Pad(
        Uuid.random(),
        "1",
        Pad.Kind.PLATED_HOLE,
        at,
        PadStack(shape, Drill(Point(drill, drill))),
        LayerSet.ALL_COPPER,
        angle,
    )

    private fun polygon(vararg corners: Int) = Polyline(corners.toList().chunked(2) { (x, y) -> Point(x * MM, y * MM) }, closed = true)

    private val zone = Zone(
        Uuid.random(),
        Polygon(polygon(0, 0, 4, 0, 4, 2, 0, 2)),
        LayerSet.of(Layer.FRONT_COPPER),
        fills = mapOf(Layer.FRONT_COPPER to ZoneFill(PolygonSet(polygon(0, 0, 1, 0, 0, 1)))),
    )

    private val table = BoardTable(
        Uuid.random(),
        TableBody(
            columnWidths = listOf(3 * MM, 2 * MM, MM),
            rowHeights = listOf(MM, 2 * MM),
            cells = listOf(0 to MM, MM to 2 * MM).flatMapIndexed { row, (top, height) ->
                listOf(0 to 3 * MM, 3 * MM to 2 * MM, 5 * MM to MM).mapIndexed { column, (left, width) ->
                    BoardTableCell(textBox("$row$column", Box(left, top, left + width, top + height)))
                }
            },
        ),
        Layer.FRONT_SILK,
    )

    private val dimension = Dimension(Uuid.random(), Dimension.Aligned(MM), mark, Point(9 * MM, MM), text("6 mm", mark, Angle(30.0)))

    private val barcode = Barcode(Uuid.random(), mark, Layer.FRONT_SILK, "code", angle = Angle(30.0), size = Point(4 * MM, 4 * MM))

    /** Things of all kinds, those that have a place of their own at [mark]. */
    private val sample = footprint(
        shape(Figure.Segment(mark, Point.ZERO)),
        text("text", mark, Angle(45.0)),
        dimension,
        barcode,
        shape(Figure.Rectangle(Point.ZERO, Point(2 * MM, MM))),
        shape(Figure.Circle(Point(MM, MM), Point(2 * MM, MM))),
        shape(Figure.Arc.through(Point(MM, 0), Point(0, MM), Point(-MM, 0))),
        shape(Figure.Bezier(mark, Point(MM, MM), Point(2 * MM, -MM), Point(5 * MM, 0))),
        shape(Figure.Polygon(polygon(3, -2, 5, 0, 4, 4))),
        shape(Figure.Ellipse(Point(MM, 0), MM, MM / 2, Angle(30.0), Angle(10.0), Angle(100.0))),
        textBox("box", Box(0, 0, 4 * MM, 2 * MM), Angle(45.0)),
        table,
    ).copy(
        pads = listOf(pad(rectangle(MM), MM / 2, angle = Angle(45.0))),
        points = listOf(ReferencePoint(Uuid.random(), mark, Layer.FRONT_SILK)),
        zones = listOf(zone),
    )

    private fun footprint(vararg drawings: BoardDrawing) =
        Footprint(Uuid.random(), LibraryId("", "Part"), Layer.FRONT_COPPER, drawings = drawings.toList())

    private fun Footprint.at(offset: Point, degrees: Double, scaleX: Double = 1.0, scaleY: Double = 1.0) =
        copy(transform = Transform(offset, Angle(degrees), scaleX, scaleY))

    private fun Footprint.turnedOver(center: Point, flip: Flip) = flipped(center, TurnOver(flip, 2))

    private inline fun <reified T : BoardDrawing> Footprint.drawn(index: Int = 0): T = placed.drawings.filterIsInstance<T>()[index]

    private fun Footprint.marks(): List<Point> = listOf(
        placed.pads.single().at,
        assertIs<Figure.Segment>(drawn<BoardShape>().figure).start,
        drawn<BoardText>().at,
        drawn<Dimension>().start,
        drawn<Dimension>().text.at,
        drawn<Barcode>().at,
        placed.points.single().at,
    )

    private fun checkTogether(footprint: Footprint): Point = footprint.marks().distinct().single()

    private fun assertNear(expected: Point, actual: Point, reach: Int = 1) =
        assertTrue(abs(expected.x - actual.x) <= reach && abs(expected.y - actual.y) <= reach, "$expected, $actual")

    private val places = listOf(
        Triple(0.0, 1.0, 1.0),
        Triple(90.0, 1.0, 1.0),
        Triple(30.0, 1.0, 1.0),
        Triple(33.0, 2.0, 2.0),
        Triple(217.5, 1.3, 2.7),
    ).map { (angle, x, y) -> sample.at(Point(50 * MM, 30 * MM), angle, x, y) }

    @Test
    fun partsStayTogetherWhateverHappensToTheirFootprint() = places.forEach { start ->
        assertEquals(start.transform.apply(mark), checkTogether(start))
        val turned = start.rotated(start.at, Angle(17.0)) as Footprint
        val moved = turned.moved(Point(7 * MM, -3 * MM)) as Footprint
        assertEquals(checkTogether(turned) + Point(7 * MM, -3 * MM), checkTogether(moved))
        val scaled = moved.rescaled(moved.at, 1.3, 2.7)
        assertEquals(scaled.transform.apply(mark), checkTogether(scaled))
        for (flip in Flip.entries) {
            assertNear(
                checkTogether(scaled).mirrored(scaled.at, flip),
                checkTogether(scaled.turnedOver(scaled.at, flip)),
            )
        }
    }

    @Test
    fun whatAFootprintHoldsDoesNotChangeWhenItMovesOrTurns() = places.forEach { start ->
        val there = start.rotated(Point(MM, 2 * MM), Angle(30.0)).moved(Point(MM, MM)) as Footprint
        assertSame(start.pads, there.pads)
        assertEquals(start.drawings, there.drawings)
        assertSame(start.zones, there.zones)
        assertSame(start.points, there.points)
        val back = there.moved(Point(-MM, -MM)).rotated(Point(MM, 2 * MM), Angle(-30.0)) as Footprint
        assertNear(start.at, back.at)
        assertEquals(start.transform.rotation.degrees, back.transform.rotation.degrees, 1e-9)
    }

    @Test
    fun turningOverTwiceChangesNothing() = places.forEach { start ->
        for (flip in Flip.entries) {
            for (center in listOf(start.at, Point(12 * MM, 5 * MM))) {
                val once = start.turnedOver(center, flip)
                assertNotEquals(start.drawings, once.drawings)
                assertEquals(Layer.BACK_COPPER, once.layer)
                val twice = once.turnedOver(center, flip)
                assertEquals(start.transform.offset, twice.transform.offset)
                assertEquals(start.transform.rotation.degrees, twice.transform.rotation.degrees, 1e-9)
                assertEquals(start.marks(), twice.marks())
                start.placed.drawings.zip(twice.placed.drawings).filter { it.first is BoardShape }.forEach { (before, after) ->
                    val (a, b) = listOf(before, after).map { (it as BoardShape).figure.box() }
                    assertNear(a.origin, b.origin)
                    assertNear(a.end, b.end)
                }
                assertEquals(start.drawn<BoardTextBox>().content.format.angle, twice.drawn<BoardTextBox>().content.format.angle)
                assertNear(Point.ZERO, Point(((start.drawn<Barcode>().angle - twice.drawn<Barcode>().angle).degrees * MM).toInt(), 0))
            }
        }
    }

    @Test
    fun turningOverMirrorsTheAreasOfZones() = places.forEach { start ->
        val center = Point(20 * MM, 10 * MM)
        val turned = start.turnedOver(center, Flip.TOP_BOTTOM)
        assertEquals(LayerSet.of(Layer.BACK_COPPER), turned.zones.single().layers)
        val before = checkNotNull(start.placed.zones.single().outline).outline.points.toList()
        val after = checkNotNull(turned.placed.zones.single().outline).outline.points.toList()
        before.zip(after).forEach { (a, b) -> assertNear(a.mirrored(center, Flip.TOP_BOTTOM), b) }
    }

    @Test
    fun linesAndAreasAreWhereTheFootprintPutsTheirPoints() = places.forEach { place ->
        val transform = place.transform
        val bezier = sample.drawings.firstNotNullOf { (it as? BoardShape)?.figure as? Figure.Bezier }
        val curve = place.placed.drawings.firstNotNullOf { (it as? BoardShape)?.figure as? Figure.Bezier }
        assertEquals(transform.apply(bezier.startControl), curve.startControl)
        assertEquals(transform.apply(bezier.endControl), curve.endControl)
        assertEquals(transform.apply(bezier.end), curve.end)
        val corners = place.drawings.map { (it as? BoardShape)?.figure }.indexOfFirst { it is Figure.Polygon }
        val own = assertIs<Figure.Polygon>((place.drawings[corners] as BoardShape).figure).line
        val line = assertIs<Figure.Polygon>((place.placed.drawings[corners] as BoardShape).figure).line
        assertEquals(own.points.toList().map(transform::apply), line.points.toList())
        val area = checkNotNull(place.placed.zones.single().outline).outline
        assertEquals(checkNotNull(zone.outline).outline.points.toList().map(transform::apply), area.points.toList())
        val filled = place.placed.zones.single().fills.getValue(Layer.FRONT_COPPER).polygons
        assertTrue(filled.covers(transform.apply(Point(MM / 4, MM / 4))))
    }

    @Test
    fun rectanglesTurnAsRectanglesByQuartersOnly() {
        val figure = Figure.Rectangle(Point(-MM, -MM / 2), Point(MM, MM / 2))
        val footprint = footprint(shape(figure))
        val upright = assertIs<Figure.Rectangle>(footprint.at(Point.ZERO, 90.0).drawn<BoardShape>().figure).box()
        assertEquals(Point(MM, 2 * MM), Point(upright.width.toInt(), upright.height.toInt()))
        assertEquals(4, assertIs<Figure.Polygon>(footprint.at(Point.ZERO, 30.0).drawn<BoardShape>().figure).line.size)
        val changed = (footprint.at(Point.ZERO, 0.0, 2.0).rotated(Point.ZERO, Angle(30.0)) as Footprint).rescaled(Point.ZERO, 1.5, 1.0)
        val back = (changed.rotated(Point.ZERO, Angle(-30.0)) as Footprint).rescaled(Point.ZERO, 1 / 3.0, 1.0)
        assertEquals(figure, back.drawn<BoardShape>().figure)
    }

    private fun placedRound(figure: Figure, angle: Double, x: Double, y: Double): Figure =
        footprint(shape(figure)).at(Point.ZERO, angle, x, y).drawn<BoardShape>().figure

    @Test
    fun circlesAndArcsStretchToEllipses() {
        val circle = Figure.Circle(Point.ZERO, Point(MM, 0))
        assertEquals(Figure.Ellipse(Point.ZERO, 2 * MM, MM), placedRound(circle, 0.0, 2.0, 1.0))
        assertEquals(-30.0, assertIs<Figure.Ellipse>(placedRound(circle, 30.0, 2.0, 1.0)).rotation.degrees, 1e-3)
        val high = assertIs<Figure.Ellipse>(placedRound(circle, 0.0, 1.0, 3.0))
        assertEquals(listOf(3 * MM, MM), listOf(high.majorRadius, high.minorRadius))
        assertEquals(90.0, high.rotation.degrees, 1e-9)
        assertEquals(2 * MM, assertIs<Figure.Circle>(placedRound(circle, 0.0, 2.0, 2.0)).radius)
        val arc = Figure.Arc.about(Point.ZERO, Point(MM, 0), Point(0, MM))
        val stretched = assertIs<Figure.Ellipse>(placedRound(arc, 0.0, 2.0, 1.0))
        assertEquals(listOf(2 * MM, MM), listOf(stretched.majorRadius, stretched.minorRadius))
        assertEquals(0.0, checkNotNull(stretched.startAngle).degrees, 1e-6)
        assertEquals(90.0, checkNotNull(stretched.endAngle).degrees, 1e-6)
        assertIs<Figure.Arc>(placedRound(arc, 0.0, 2.0, 2.0))
    }

    @Test
    fun ellipsesStretchToOtherEllipses() {
        val ellipse = Figure.Ellipse(Point(MM, 0), MM, MM / 2)
        assertEquals(Figure.Ellipse(Point(2 * MM, 0), 2 * MM, MM), placedRound(ellipse, 0.0, 2.0, 2.0))
        assertEquals(Figure.Ellipse(Point(2 * MM, 0), 2 * MM, MM / 2), placedRound(ellipse, 0.0, 2.0, 1.0))
        val turned = assertIs<Figure.Ellipse>(placedRound(ellipse, 30.0, 2.0, 1.0))
        assertNear(Point(2 * MM, MM / 2), Point(turned.majorRadius, turned.minorRadius))
        assertEquals(-30.0, turned.rotation.degrees, 1e-3)
        val (even, uneven) = listOf(2.0, 2.1).map { assertIs<Figure.Ellipse>(placedRound(ellipse, 30.0, 2.0, it)) }
        assertEquals(even.majorRadius.toDouble(), uneven.majorRadius.toDouble(), 0.01 * even.majorRadius)
        assertEquals(even.minorRadius.toDouble(), uneven.minorRadius.toDouble(), 0.06 * even.minorRadius)
        assertEquals(even.rotation.degrees, uneven.rotation.degrees, 1.0)
        val slanted = placedRound(ellipse.copy(rotation = Angle(45.0)), 0.0, 2.0, 1.0).box()
        assertEquals(hypot(2.0, 1.0) * 1_414_213.562, slanted.width.toDouble(), 10.0)
        assertEquals(hypot(2.0, 1.0) * 1_414_213.562 / 2, slanted.height.toDouble(), 10.0)
    }

    @Test
    fun sizesGrowWithTheFootprint() {
        val placed = sample.at(Point.ZERO, 0.0, 2.0, 1.5)
        assertEquals(Point(2 * MM, 3 * MM / 4), placed.drawn<BoardText>().content.format.size)
        assertEquals(Point(18 * MM, 3 * MM / 2), placed.drawn<Dimension>().end)
        assertEquals(Point(8 * MM, 6 * MM), placed.drawn<Barcode>().size)
        val body = placed.drawn<BoardTable>().body
        assertEquals(listOf(6 * MM, 4 * MM, 2 * MM), body.columnWidths)
        assertEquals(listOf(3 * MM / 2, 3 * MM), body.rowHeights)
        assertEquals(Box(10 * MM, 3 * MM / 2, 12 * MM, 9 * MM / 2), body.cells.last().box.outline.box())
        val twice = sample.at(Point.ZERO, 0.0, 2.0, 2.0)
        assertEquals(MM / 5, twice.drawn<BoardShape>().graphic.stroke.width)
        assertEquals(MM / 5, twice.drawn<BoardText>().content.format.thickness)
        assertEquals(Point(2 * MM, 2 * MM), twice.placed.pads.single().size(Layer.FRONT_COPPER))
        assertEquals(MM, twice.placed.pads.single().widestHole?.width)
    }

    @Test
    fun roundPadsStayRound() {
        val placed = sample.copy(
            pads = listOf(pad(PadShape(size = Point(MM, MM)), 2 * MM / 5)),
        ).at(Point.ZERO, 0.0, 2.0, 1.0).placed.pads.single()
        assertEquals(Point(3 * MM / 2, 3 * MM / 2), placed.size(Layer.FRONT_COPPER))
        assertEquals(3 * MM / 5, placed.widestHole?.width)
    }

    @Test
    fun partsOfPadsAreInTheFrameOfThePad() {
        val figure = Figure.Polygon(polygon(0, 0, 4, 0, 4, 3, 0, 3))
        val custom = rectangle(
            MM,
        ).copy(kind = PadShape.Kind.CUSTOM, anchor = PadShape.Kind.RECTANGLE, primitives = listOf(PadPrimitive(figure)))
        val footprint = sample.copy(pads = listOf(pad(custom)))
        fun box(footprint: Footprint) = footprint.placed.pads.single().shape(Layer.FRONT_COPPER).box
        val own = box(footprint.at(Point.ZERO, 0.0))
        val grown = box(footprint.at(Point.ZERO, 0.0, 2.0, 1.5))
        assertEquals(own.width * 2.0, grown.width.toDouble(), 10.0)
        assertEquals(own.height * 1.5, grown.height.toDouble(), 10.0)
        val turned = footprint.at(Point(50 * MM, 20 * MM), 0.0, 2.0, 1.0).turnedOver(Point.ZERO, Flip.TOP_BOTTOM)
        val mirrored = assertIs<Figure.Polygon>(turned.pads.single().stack.shape(Layer.BACK_COPPER).primitives.single().figure)
        assertEquals(figure.line.points.toList().map { Point(it.x, -it.y) }, mirrored.line.points.toList())
    }

    @Test
    fun anglesAddUp() {
        val turned = sample.at(Point.ZERO, 90.0)
        assertEquals(Angle(135.0), turned.placed.pads.single().angle)
        assertEquals(Angle(135.0), turned.drawn<BoardText>().content.format.angle)
        assertEquals(Angle(135.0), turned.drawn<BoardTextBox>().content.format.angle)
        assertEquals(Angle(120.0), turned.drawn<Dimension>().text.content.format.angle)
        assertEquals(Angle(120.0), turned.drawn<Barcode>().angle)
    }

    @Test
    fun codesTurnOverAsTextsDo() = places.forEach { place ->
        val same = place.copy(drawings = listOf(text("text", mark, Angle(75.0)), barcode.copy(angle = Angle(75.0))))
        for (flip in Flip.entries) {
            val turned = same.turnedOver(same.at, flip)
            val difference = (turned.drawn<BoardText>().content.format.angle - turned.drawn<Barcode>().angle).normalized().degrees
            assertEquals(0.0, minOf(difference, 360.0 - difference), 1e-6, "$flip ${place.transform.rotation}")
        }
    }

    @Test
    fun boxesOfTextsKeepTheirSides() {
        for (degrees in listOf(0.0, 90.0, 33.0)) {
            val box = assertIs<Figure.Rectangle>(sample.at(Point(50 * MM, 0), degrees).drawn<BoardTextBox>().outline).box()
            assertEquals(Point(4 * MM, 2 * MM), Point(box.width.toInt(), box.height.toInt()))
        }
        val corners = Figure.Polygon(polygon(0, 0, 4, 0, 4, 2, 0, 2))
        val odd = footprint(textBox("box", Box(0, 0, MM, MM)).copy(outline = corners)).at(Point(50 * MM, 0), 33.0)
        val line = assertIs<Figure.Polygon>(odd.drawn<BoardTextBox>().outline).line
        assertEquals(corners.line.points.toList().map(odd.transform::apply), line.points.toList())
    }

    private fun BoardTextBox.middle(): Point = (outline as Figure.Rectangle).box().center

    @Test
    fun cellsOfATableTurnAboutTheFootprint() {
        for (degrees in listOf(0.0, 90.0, 33.0)) {
            val placed = sample.at(Point(50 * MM, 30 * MM), degrees, 1.0, 2.0)
            table.body.cells.zip(placed.drawn<BoardTable>().body.cells).forEach { (own, cell) ->
                assertNear(placed.transform.apply(own.box.middle()), cell.box.middle())
                assertEquals(Angle(degrees), cell.box.content.format.angle)
            }
            assertEquals(6, placed.drawn<BoardTable>().body.cells.distinctBy { it.box.middle() }.size)
        }
    }

    @Test
    fun aTableTurnsOverAboutTheFootprintAndStaysInReadingOrder() {
        val turned = sample.at(Point(50 * MM, 30 * MM), 0.0).turnedOver(Point(50 * MM, 30 * MM), Flip.LEFT_RIGHT)
        val body = turned.drawn<BoardTable>().body
        assertEquals(listOf("02", "01", "00", "12", "11", "10"), body.cells.map { it.box.content.text })
        assertEquals(listOf(MM, 2 * MM, 3 * MM), body.columnWidths)
        assertEquals(listOf(MM, 2 * MM), body.rowHeights)
        assertEquals(
            Box(44 * MM, 30 * MM, 50 * MM, 33 * MM),
            body.cells.fold(Box.EMPTY) { box, cell -> box.merged(cell.box.middle().let { Box(it.x, it.y, it.x, it.y) }.inflated(0)) }
                .let { Box(it.left - MM / 2, it.top - MM / 2, it.right + 3 * MM / 2, it.bottom + MM) },
        )
    }

    @Test
    fun aFootprintGrowsAboutAnyPoint() {
        val start = sample.at(Point(10 * MM, 20 * MM), 0.0)
        val center = Point(15 * MM, 18 * MM)
        val grown = start.rescaled(center, 2.0, 1.5)
        assertEquals(Point(5 * MM, 21 * MM), grown.at)
        assertEquals(listOf(2.0, 1.5), listOf(grown.transform.scaleX, grown.transform.scaleY))
        val back = grown.rescaled(center, 0.5, 1 / 1.5)
        assertNear(start.at, back.at, 2)
        assertEquals(1.0, back.transform.scaleY, 1e-9)
        assertEquals(listOf(3.0, 1.5), grown.rescaled(center, 1.5, 1.0).transform.let { listOf(it.scaleX, it.scaleY) })
    }

    @Test
    fun aGrownFootprintHasNoFills() {
        assertTrue(sample.zones.single().fills.isNotEmpty())
        assertTrue(sample.rescaled(Point.ZERO, 2.0, 2.0).zones.single().fills.isEmpty())
    }

    @Test
    fun aNewAnchorLeavesEverythingInItsPlace() = places.forEach { start ->
        val model = FileModel("part.step", ModelPlace(offset = Vector(1.0, 1.0, 1.0)))
        val anchored = start.copy(models = listOf(model)).anchoredAt(mark)
        assertEquals(start.transform.apply(mark), anchored.at)
        assertEquals(Point.ZERO, anchored.pads.single().at)
        assertNear(checkTogether(start), checkTogether(anchored))
        assertEquals(Vector(-2.0, -1.0, 1.0), assertIs<FileModel>(anchored.models.single()).place.offset)
    }
}
