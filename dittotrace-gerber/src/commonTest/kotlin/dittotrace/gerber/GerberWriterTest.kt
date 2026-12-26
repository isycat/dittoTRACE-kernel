package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class GerberWriterTest {
    private fun file(format: GerberFormat = GerberFormat(), draw: GerberWriter.() -> Unit): String =
        GerberWriter(format).apply(draw).file(emptyList(), "").decodeToString()

    private fun drawn(format: GerberFormat = GerberFormat(), draw: GerberWriter.() -> Unit): List<String> =
        file(format, draw).substringAfter("G04 APERTURE END LIST*\n").removeSuffix("M02*\n").trim().lines()

    private fun apertures(draw: GerberWriter.() -> Unit): List<String> = file(draw = draw).lines().filter { it.startsWith("%ADD") }

    @Test
    fun aSegmentOfNoLengthIsOneDot() {
        val file = file { segment(Segment(Point.ZERO, Point.ZERO), 2_000_000) }
        assertContains(file, "C,2.000000")
        assertFalse("C,0.000000" in file)
        assertFalse("G02" in file || "G03" in file)
        assertEquals(1, Regex("D01\\*").findAll(file).count())
        assertContains(file, "X0Y0D02*\nX0Y0D01*\n")
    }

    @Test
    fun aFileSaysWhatItIsBeforeItDraws() {
        val expected = """
            %TF.Part,Single*%
            %FSLAX45Y45*%
            G04 Gerber Fmt 4.5, Leading zero omitted, Abs format (unit mm)*
            G04 made by hand*
            %MOMM*%
            %LPD*%
            G01*
            G04 APERTURE LIST*
            G04 APERTURE END LIST*
            M02*

        """.trimIndent()
        assertEquals(expected, GerberWriter(GerberFormat(decimals = 5)).file(listOf("TF.Part,Single"), "made by hand").decodeToString())
    }

    @Test
    fun yPointsUpAndPlacesCountFromTheOrigin() {
        val writer = GerberWriter(GerberFormat(decimals = 5), Point(1_000_000, 1_000_000))
        writer.flash(FlashedShape.Circle(500_000), Point(3_000_000, 4_000_015))
        assertContains(writer.file(emptyList(), "").decodeToString(), "X200000Y-300002D03*")
    }

    @Test
    fun attributesAreSaidOnceAndTakenBack() {
        val pad = ItemAttributes(ApertureFunction.SURFACE_PAD, PinName("R1", "1", "a,b"), "Netz_ü", "R1")
        val lines = drawn {
            flash(FlashedShape.Circle(10), Point.ZERO, pad)
            flash(FlashedShape.Circle(10), Point(1, 0), pad.copy(pin = PinName("R1", "2")))
            segment(Segment(Point.ZERO, Point(1, 1)), 10, ItemAttributes(net = "Netz_ü"))
            segment(Segment(Point.ZERO, Point(1, 1)), 10)
        }
        val expected = listOf(
            "D10*", "%TO.P,R1,1,a\\u002Cb*%", "%TO.N,Netz_\\u00FC*%", "X0Y0D03*",
            "%TO.P,R1,2*%", "X1Y0D03*",
            "%TD*%", "%TO.N,Netz_\\u00FC*%", "D11*", "X0Y0D02*", "X1Y-1D01*",
            "%TD*%", "X0Y0D02*", "X1Y-1D01*",
        )
        assertEquals(expected, lines)
    }

    @Test
    fun olderReadersGetAttributesAsComments() {
        val file = file(GerberFormat(isExtended = false)) {
            flash(FlashedShape.Circle(10), Point.ZERO, ItemAttributes(ApertureFunction.VIA_PAD, net = "A"))
        }
        assertContains(file, "G04 #@! TA.AperFunction,ViaPad*\n%ADD10C,0.000010*%\nG04 #@! TD*\n")
        assertContains(file, "G04 #@! TO.N,A*\n")
        assertFalse("%T" in file)
    }

    @Test
    fun padsTurnedByQuartersNeedNoMacro() {
        val size = Point(2_000_000, 1_000_000)
        val lines = apertures {
            flash(FlashedShape.Rectangle(size), Point.ZERO)
            flash(FlashedShape.Rectangle(size, Angle.QUARTER), Point.ZERO)
            flash(FlashedShape.Oval(size, Angle.HALF), Point.ZERO)
            flash(FlashedShape.Oval(size, Angle(-90.0)), Point.ZERO)
        }
        val expected = listOf(
            "%ADD10R,2.000000X1.000000*%",
            "%ADD11R,1.000000X2.000000*%",
            "%ADD12O,2.000000X1.000000*%",
            "%ADD13O,1.000000X2.000000*%",
        )
        assertEquals(expected, lines)
    }

    @Test
    fun padsOfTheSameShapeShareAnAperture() {
        val shape = PolygonSet(Polyline(listOf(Point(0, 0), Point(1000, 0), Point(0, 700)), closed = true))
        val file = file {
            listOf(0.0, 30.0, 45.0).forEach { degrees ->
                val at = Point(5000, 5000)
                flash(FlashedShape.Area(shape.rotated(Angle(degrees), Point.ZERO).moved(at), Angle(degrees)), at)
            }
        }
        assertEquals(1, Regex("%AMFreePoly").findAll(file).count())
        assertContains(file, "%ADD11FreePoly0,30.000000*%")
    }

    @Test
    fun cutCornersMakePolygonsOfTheirNumber() {
        val pad = FlashedShape.ChamferedRectangle(Point(1000, 1000), 0, 0.2, ChamferedCorners(topLeft = true), Angle(10.0))
        val file = file {
            flash(pad, Point.ZERO)
            flash(pad.copy(chamfered = ChamferedCorners(topLeft = true, topRight = true)), Point.ZERO)
        }
        assertContains(file, "%ADD10Outline5P,")
        assertContains(file, "%ADD11Outline6P,")
        assertContains(file, "4,1,5,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$1,$2,$11*%")
    }

    @Test
    fun withoutMacrosPadsAreRegions() {
        val lines = drawn(GerberFormat(hasMacros = false)) {
            flash(FlashedShape.RoundedRectangle(Point(4000, 2000), 500), Point.ZERO, ItemAttributes(ApertureFunction.SURFACE_PAD))
        }
        val expected = """
            %TA.AperFunction,SMDPad,CuDef*%
            G36*
            G01*
            X-2000Y-500D02*
            X-2000Y500D01*
            G75*
            G02*
            X-1500Y1000I500J0D01*
            G01*
            X1500Y1000D01*
            G75*
            G02*
            X2000Y500I0J-500D01*
            G01*
            X2000Y-500D01*
            G75*
            G02*
            X1500Y-1000I-500J0D01*
            G01*
            X-1500Y-1000D01*
            G75*
            G02*
            X-2000Y-500I0J500D01*
            G01*
            G37*
            %TD.AperFunction*%
        """.trimIndent()
        assertEquals(expected.lines(), lines)
    }

    @Test
    fun regionsKeepTheirArcs() {
        val line = Polyline()
        line.add(Point(0, 0))
        line.add(Arc.about(Point(1_000_000, 0), Point(2_000_000, 0), Angle(90.0)))
        line.isClosed = true
        assertEquals(1, drawn { region(line) }.count { it == "G02*" || it == "G03*" })
    }

    @Test
    fun aTinyArcIsDrawnInSteps() {
        val lines = drawn { arc(ArcPlace(Point.ZERO, 20.0, Angle.ZERO, Angle.QUARTER), 1000) }
        assertFalse(lines.any { it.startsWith("G0") })
        assertEquals("X0Y-20D01*", lines.last())
    }

    @Test
    fun whatIsTakenAwayIsDrawnInTheOtherPolarity() {
        assertEquals(listOf("%LPC*%", "%LPD*%"), drawn { listOf(false, true).forEach(::polarity) })
    }
}
