package dittotrace.drawing.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SvgReaderTest {
    private fun svg(items: String) =
        """<?xml version="1.0"?><!-- made by hand --><svg xmlns="http://www.w3.org/2000/svg" width="100mm" height="50mm"
        viewBox="0 0 100 50">$items</svg>"""

    private val print = DrawingUse(isOutline = false)

    private fun figures(items: String): List<Figure> = readSvg(svg(items)).shapes.map { it.graphic.figure }

    private fun mm(x: Double, y: Double) = Point((x * 1_000_000).toInt(), (y * 1_000_000).toInt())

    private fun assertNear(expected: Point, actual: Point, by: Int = 2) =
        assertTrue(abs(expected.x - actual.x) <= by && abs(expected.y - actual.y) <= by, "$actual is not at $expected")

    private fun area(items: String): Double =
        readSvg(svg(items), print).shapes.sumOf { abs((it.graphic.figure as Figure.Polygon).line.signedArea) } / 1e12

    @Test
    fun aRoundedOutlineHasLinesAndArcs() {
        val figures = figures("<rect x='10' y='10' width='30' height='20' rx='3'/>")
        assertEquals(4, figures.count { it is Figure.Arc })
        assertEquals(4, figures.count { it is Figure.Segment })
        val arc = figures.filterIsInstance<Figure.Arc>().first()
        assertNear(mm(37.0, 13.0), arc.center)
        assertEquals(setOf(mm(37.0, 10.0), mm(40.0, 13.0)), setOf(arc.start, arc.end))
    }

    @Test
    fun pathsAreReadWithAllShortForms() {
        val figure = figures("<path d='M1 1h3v2l-1-1.5.5.5H1z'/>").single() as Figure.Polygon
        val points = figure.line.points.let { list -> List(list.size) { list[it] } }
        assertEquals(listOf(mm(1.0, 1.0), mm(4.0, 1.0), mm(4.0, 3.0), mm(3.0, 1.5), mm(3.5, 2.0), mm(1.0, 2.0)), points)
        val curves = figures("<path d='M0,0C1,0 2,1 2,2s1,2 2,2Q5 4 5 5t1 1'/>").map { it as Figure.Bezier }
        assertEquals(mm(2.0, 3.0), curves[1].startControl)
        assertNear(mm(5.0, 5.0 + 2.0 / 3), curves[3].startControl)
        assertEquals(mm(6.0, 6.0), curves[3].end)
    }

    @Test
    fun arcsTakeTheSideThatTheirFlagsSay() {
        fun mid(flags: String) = (figures("<path d='M10 0A10 10 0 $flags 0 10'/>").single() as Figure.Arc)
        assertNear(mm(0.0, 0.0), mid("0 1").center)
        assertNear(mm(7.0710678, 7.0710678), mid("0 1").mid)
        assertNear(mm(10.0, 10.0), mid("0 0").center)
        assertNear(mm(10.0, 10.0), mid("1 1").center)
        assertNear(mm(0.0, 0.0), mid("10").center)
        // Radii that are too small grow.
        assertNear(mm(5.0, 0.0), (figures("<path d='M0 0A1 1 0 0 1 10 0'/>").single() as Figure.Arc).center)
    }

    @Test
    fun transformsAndGroupsAddUp() {
        val items = "<g id='Holes' transform='translate(10 5) scale(2)'><circle cx='1' cy='1' r='1' transform='rotate(90)'/></g>"
        val shape = readSvg(svg(items)).shapes.single()
        val circle = assertIs<Figure.Circle>(shape.graphic.figure)
        assertNear(mm(8.0, 7.0), circle.center)
        assertEquals(2_000_000, circle.radius)
        assertEquals("Holes", shape.layer)
        val slanted = figures("<circle r='1' transform='matrix(1 0 0 2 0 0)'/>")
        assertTrue(slanted.all { it is Figure.Bezier })
    }

    @Test
    fun filledShapesKeepTheirHoles() {
        assertEquals(84.0, area("<path fill-rule='evenodd' d='M0 0h10v10h-10zM3 3h4v4h-4z'/>"), 1e-6)
        assertEquals(100.0, area("<path d='M0 0h10v10h-10zM3 3h4v4h-4z'/>"), 1e-6)
        assertEquals(84.0, area("<path d='M0 0h10v10h-10zM3 3v4h4v-4z'/>"), 1e-6)
        assertEquals(PI * 9, area("<circle cx='5' cy='5' r='3'/>"), 0.03)
    }

    @Test
    fun stylesSayWhatIsFilledAndDrawn() {
        val items = "<style>.cut{fill:none;stroke:#000;stroke-width:0.2} #x{stroke-width:.3}</style>" +
            "<path class='cut' d='M0 0H5'/><path id='x' class='cut' d='M0 0H5'/><rect width='2' height='2' style='display:none'/>" +
            "<rect width='2' height='2'/>"
        val shapes = readSvg(svg(items), print).shapes.map { it.graphic }
        assertEquals(listOf(200_000, 300_000, 0), shapes.map { it.stroke.width })
        assertEquals(listOf(Fill.Kind.NONE, Fill.Kind.NONE, Fill.Kind.OUTLINE), shapes.map { it.fill.kind })
    }

    @Test
    fun whatIsUsedAgainIsDrawnAgain() {
        val figures = figures("<defs><path id='p' d='M0 0H1'/></defs><use href='#p' x='2'/><use xlink:href='#p' y='3'/><text>Hi</text>")
        assertEquals(listOf(Figure.Segment(mm(2.0, 0.0), mm(3.0, 0.0)), Figure.Segment(mm(0.0, 3.0), mm(1.0, 3.0))), figures)
        assertEquals(1, readSvg(svg("<text>Hi</text>")).notices.size)
    }

    @Test
    fun aFileWithoutSizesHas96UnitsToTheInch() {
        val line = readSvg("<svg><line x2='96'/></svg>").shapes.single().graphic.figure
        assertEquals(Figure.Segment(Point(0, 0), Point(25_400_000, 0)), line)
        assertFailsWith<IllegalArgumentException> { readSvg("<html></html>") }
        assertFailsWith<IllegalArgumentException> { readSvg("plain") }
    }

    @Test
    fun aPathAloneIsReadAboutAnOriginOfItsOwn() {
        val use = DrawingUse(scale = 2.0)
        val origin = RealPoint(10.0, 20.0)
        assertEquals(Figure.Segment(mm(0.0, 0.0), mm(6.0, -2.0)), readSvgPath("M 10 20 l 3 -1", use, origin).single().figure)
        val filled = readSvgPath("M 10 20 h 1 v 1 h -1 z", use.copy(isOutline = false), origin).single()
        assertEquals(Fill.Kind.OUTLINE, filled.fill.kind)
    }
}
