package dittotrace.schematic.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.model.LibraryId
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.Drawing
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.SheetFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val ARROW = LineEnding(LineEnding.Style.ARROW, 508, 254, Stroke(76))
private val OPEN_ARROW = LineEnding(LineEnding.Style.ARROW_OPEN, 762, 508, Stroke(102))

private fun line(points: List<Point>, closed: Boolean = false) = Figure.Polygon(Polyline(points, closed))

private fun throughLibrary(vararg graphics: Graphic): List<Graphic> {
    val symbol = LibrarySymbol(LibraryId("", "Shapes"), items = graphics.map { LibraryGraphic(it) })
    val read = readSymbolLibrary(writeSymbolLibrary(listOf(symbol)))
    return read.symbols.getValue("Shapes").items.map { (it as LibraryGraphic).graphic }
}

private fun throughSheet(graphic: Graphic): Graphic {
    val sheet = SheetFile(Uuid.random(), items = Table.of(listOf(Drawing(Uuid.random(), graphic))))
    return (readSchematicFile(writeSchematicFile(SchematicFile(sheet))).sheet.items[0] as Drawing).graphic
}

private fun ellipse(center: Point, major: Int, minor: Int, turn: Double, start: Double? = null, end: Double? = null) =
    Figure.Ellipse(center, major, minor, Angle(turn), start?.let(::Angle), end?.let(::Angle))

private fun solid(width: Int) = Stroke(width, LineStyle.SOLID)

class ShapeFileTest {
    @Test
    fun symbolLibraryLineEndingsRoundTrip() {
        val figures = listOf(
            line(listOf(Point(0, 0), Point(1000, 0), Point(1000, 500))),
            Figure.Arc.through(Point(0, 1000), Point(500, 1500), Point(1000, 1000)),
            Figure.Bezier(Point(0, 2000), Point(300, 2500), Point(700, 1500), Point(1000, 2000)),
        )
        val read = throughLibrary(*figures.map { Graphic(it, solid(50), startEnding = ARROW, endEnding = OPEN_ARROW) }.toTypedArray())
        assertEquals(figures.toSet(), read.map { it.figure }.toSet())
        assertTrue(read.all { it.startEnding == ARROW && it.endEnding == OPEN_ARROW })
    }

    @Test
    fun symbolLibraryClosedPolygonRoundTrip() {
        val triangle = Graphic(line(listOf(Point(0, 0), Point(2540, 0), Point(1270, 2540)), closed = true), solid(254))
        assertEquals(listOf(triangle), throughLibrary(triangle))
    }

    @Test
    fun symbolLibraryOpenPolylineRoundTrip() {
        val open = Graphic(line(listOf(Point(0, 0), Point(2540, 0), Point(1270, 2540))), solid(254))
        assertEquals(listOf(open), throughLibrary(open))
    }

    @Test
    fun symbolLibraryPolylineWithEndingsStaysOpenWhenItReturnsToItsStart() {
        val outline = line(listOf(Point(0, 0), Point(2540, 0), Point(1270, 2540), Point(0, 0)))
        val graphic = Graphic(outline, solid(254), startEnding = ARROW, endEnding = OPEN_ARROW)
        assertEquals(listOf(graphic), throughLibrary(graphic))
        assertFalse((throughLibrary(graphic).single().figure as Figure.Polygon).line.isClosed)
    }

    @Test
    fun schematicClosedEllipse() = assertKept(ellipse(Point(2540, 5080), 1270, 762, 30.0))

    @Test
    fun schematicEllipseArc() = assertKept(ellipse(Point.ZERO, 1016, 635, 45.0, 20.0, 160.0))

    @Test
    fun schematicEllipseNegativeRotation() = assertKept(ellipse(Point.ZERO, 2000, 1000, -60.0))

    @Test
    fun schematicEllipseStrokeAndFill() {
        val stroke = Stroke(50, LineStyle.DASH)
        val read = throughSheet(Graphic(ellipse(Point(1000, 1000), 500, 300, 0.0), stroke, Fill(Fill.Kind.OUTLINE)))
        assertEquals(stroke, read.stroke)
        assertEquals(Fill.Kind.COLOR, read.fill.kind)
    }

    @Test
    fun symbolEllipse() = assertKeptInLibrary(ellipse(Point.ZERO, 508, 254, 15.0))

    @Test
    fun symbolEllipseArc() = assertKeptInLibrary(ellipse(Point.ZERO, 762, 381, -45.0, 30.0, 300.0))

    @Test
    fun symbolEllipseWithFill() = assertKeptInLibrary(ellipse(Point.ZERO, 762, 381, 0.0), Fill(Fill.Kind.OUTLINE))

    @Test
    fun schematicEllipseArcStartEqualsEnd() = assertKept(ellipse(Point.ZERO, 500, 300, 0.0, 90.0, 90.0))

    @Test
    fun schematicEllipseMinimumRadii() = assertKept(ellipse(Point.ZERO, 1, 1, 0.0))

    @Test
    fun schematicEllipseAllFieldsPreserved() = assertKept(ellipse(Point(3810, 7620), 2540, 1270, 77.5), Stroke(38, LineStyle.DOT))

    @Test
    fun schematicEllipseArcAllFieldsPreserved() =
        assertKept(ellipse(Point(1270, 2540), 5080, 2540, -22.5, 15.0, 315.0), Stroke(50, LineStyle.DASH_DOT))

    @Test
    fun schShapeCornerRadius() = assertKept(Figure.Rectangle(Point.ZERO, Point(100, 100), 20))

    @Test
    fun testSaveLoadHatchedPolygonPreservesClosingEdge() {
        val far = Point(500 * 254, 1000 * 254)
        val outline = line(listOf(Point.ZERO, Point(1000 * 254, 0), far, far))
        val read = throughSheet(Graphic(outline, solid(2540), Fill(Fill.Kind.HATCH)))
        assertEquals(line(listOf(Point.ZERO, Point(1000 * 254, 0), far), closed = true), read.figure)
    }

    private fun assertKept(figure: Figure, stroke: Stroke = solid(25)) =
        assertEquals(Graphic(figure, stroke), throughSheet(Graphic(figure, stroke)))

    private fun assertKeptInLibrary(figure: Figure, fill: Fill = Fill.NONE) {
        val graphic = Graphic(figure, solid(25), fill)
        assertEquals(listOf(graphic), throughLibrary(graphic))
    }
}
