package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.testkit.assertClose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ArcTest {
    @Test
    fun nullCtor() {
        val arc = Arc(Point.ZERO, Point.ZERO, Point.ZERO)
        assertEquals(0, arc.width)
        checkArc(arc, ArcProperties(Point(0, 0), Point(0, 0), Point(0, 0), ArcAngles(0.0, 0.0, 0.0), 0, Box(0, 0, 0, 0)))
    }

    @Test
    fun aFullTurnCoversARing() {
        val arc = Arc(Point(1000, 0), Point(-1000, 0), Point(1000, 0), 200)
        val ring = arc.toPolygons(5, ErrorSide.OUTSIDE)
        assertClose(PI * (1100.0 * 1100 - 900.0 * 900), ring.area, 20_000.0)
        assertTrue(ring.contains(Point(0, 1050)))
        assertFalse(ring.contains(Point.ZERO))
    }

    @Test
    fun basicSMEGeom() {
        for (c in arcSmeCases) {
            val thisArc = Arc(c.geom.startPoint, c.geom.midPoint, c.geom.endPoint, c.width)
            checkArc(thisArc, c.properties)
        }
    }

    @Test
    fun basicCPAGeom() {
        for (c in arcCases) {
            val thisArc = Arc.about(c.geom.centerPoint, c.geom.startPoint, Angle(c.geom.centerAngle), c.width)
            checkArc(thisArc, c.properties)
        }
    }

    @Test
    fun basicTTRGeom() {
        for (c in arcTtrCases) {
            for (testCase in 0 until 8) {
                val isSwapped = testCase > 3
                val seg1 = if (isSwapped) c.geom.segment2 else c.geom.segment1
                val seg2 = if (isSwapped) c.geom.segment1 else c.geom.segment2
                val expected = c.properties
                val props = if (isSwapped) {
                    ArcProperties(
                        expected.centerPoint,
                        expected.endPoint,
                        expected.startPoint,
                        ArcAngles(-expected.angles.center, expected.angles.end, expected.angles.start),
                        expected.radius,
                        expected.bbox,
                    )
                } else {
                    expected
                }
                val first = if (testCase % 2 == 1) seg1.reversed else seg1
                val second = if (testCase % 4 >= 2) seg2.reversed else seg2
                val arc = assertNotNull(Arc.fillet(first, second, c.geom.radius, c.width))
                checkArc(arc, props, Circle.ON_LINE)
            }
        }
    }

    @Test
    fun basicSECGeom() {
        for (c in arcSecCases) {
            val start = c.geom.start
            val end = c.geom.end
            val center = c.geom.center
            val cw = c.clockwise
            val thisArc = Arc.ofCenter(start, end, center, cw)
            assertEquals(c.expectedMid, thisArc.mid)
        }
    }

    @Test
    fun collideCircle() {
        for (c in arcCircleCollideCases) {
            val arc = Arc(c.geom.startPoint, c.geom.midPoint, c.geom.endPoint, 0)
            val circle = c.circle
            run {
                val contact = Contact()
                assertEquals(c.expResult, arc.collides(circle, c.arcClearance, contact))
                if (c.expResult) assertEquals(c.expDistance, contact.distance)
            }
            run {
                val contact = Contact()
                assertEquals(c.expResult, arc.withWidth(c.arcClearance * 2).collides(circle, 0, contact))
                if (c.expResult) assertEquals(0, contact.distance)
            }
        }
    }

    @Test
    fun collidePt() {
        for (c in arcPtCollideCases) {
            val arc = Arc.about(c.geom.centerPoint, c.geom.startPoint, Angle(c.geom.centerAngle))
            run {
                val contact = Contact()
                assertEquals(c.expResult, arc.collides(c.point, c.arcClearance, contact))
                if (c.expResult) assertEquals(c.expDistance, contact.distance)
            }
            run {
                val contact = Contact()
                assertEquals(c.expResult, arc.withWidth(c.arcClearance * 2).collides(c.point, 0, contact))
                if (c.expResult) assertEquals(0, contact.distance)
            }
        }
    }

    @Test
    fun collideSeg() {
        for (c in arcSegCollideCases) {
            val arc = Arc.about(c.geom.centerPoint, c.geom.startPoint, Angle(c.geom.centerAngle))
            run {
                val contact = Contact()
                assertEquals(c.expected.result, arc.collides(c.seg, c.arcClearance, contact))
                if (c.expected.result) assertEquals(c.expected.distance, contact.distance)
            }
            run {
                val contact = Contact()
                assertEquals(c.expected.result, arc.withWidth(c.arcClearance * 2).collides(c.seg, 0, contact))
                if (c.expected.result) assertEquals(0, contact.distance)
            }
            run {
                val contact = Contact()
                if (arc.collides(c.seg, c.arcClearance, contact)) assertEquals(c.expected.point, contact.at)
            }
        }
    }

    @Test
    fun collideSegReportsClosestCandidate() {
        val arc = Arc(Point(-1000000, 0), Point(0, 1000000), Point(1000000, 0), 400000)
        val seg = Segment(Point(-1000000, 1800000), Point(1000000, 1800000))
        val narrow = Contact()
        val wide = Contact()
        assertTrue(arc.collides(seg, 700000, narrow))
        assertTrue(arc.collides(seg, 1400000, wide))
        assertEquals(600000, narrow.distance)
        assertEquals(narrow.distance, wide.distance)
        assertEquals(narrow.at, wide.at)
    }

    @Test
    fun collideSegAgainstStrokedFullCircle() {
        val circle = Arc(Point(1000000, 0), Point(-1000000, 0), Point(1000000, 0), 400000)
        val nearlyClosed = Arc.about(Point(0, 0), Point(1000000, 0), Angle(330.0), 400000)
        val above = Segment(Point(-1000000, 1800000), Point(1000000, 1800000))
        for (arc in mutableListOf(circle, nearlyClosed)) {
            val contact = Contact()
            assertTrue(arc.collides(above, 700000, contact))
            assertEquals(600000, contact.distance)
            assertFalse(arc.collides(above, 500000))
            assertFalse(arc.collides(Segment(Point(-100000, 0), Point(100000, 0)), 100000))
        }
    }

    @Test
    fun collideArc() {
        for (c in arcArcCollideCases) {
            val arc1 = c.arc1.arc
            val arc2 = c.arc2.arc
            val line1 = Polyline().also { it.add(arc1) }
            val line2 = Polyline().also { it.add(arc2) }
            val resultArcToArc = arc1.collides(arc2, (c.clearance * 1e6).rounded())
            var clearance = (c.clearance * 1e6).rounded() + (arc2.width / 2)
            val resultArcToChain = arc1.collides(line2, clearance)
            clearance = (c.clearance * 1e6).rounded() + (arc1.width / 2)
            val resultChainToArc = line1.collides(arc2, clearance)
            clearance = (arc1.width / 2) + (arc2.width / 2)
            val resultChainToChain = line1.collides(line2, clearance)
            assertEquals(c.expResult, resultArcToArc)
            assertEquals(c.expResult, resultArcToChain)
            assertEquals(c.expResult, resultChainToArc)
            assertEquals(c.expResult, resultChainToChain)
        }
    }

    @Test
    fun collideArcToShapeLineChain() {
        var arc = Arc(Point(206000000, 140110000), Point(201574617, 139229737), Point(197822958, 136722959), 250000)
        var lc =
            polyline(
                listOf(
                    Point(
                        159600000,
                        142500000,
                    ),
                    Point(
                        159600000,
                        142600000,
                    ),
                    Point(
                        166400000,
                        135800000,
                    ),
                    Point(
                        166400000,
                        111600000,
                    ),
                    Point(
                        190576804,
                        111600000,
                    ),
                    Point(
                        192242284,
                        113265480,
                    ),
                    Point(192255720, 113265480), Point(203682188, 124691948), Point(203682188, 140332188), Point(206000000, 142650000),
                ),
            )
        val arcSh = arc
        val lcSh = lc
        assertTrue(arcSh.collides(lc, 100000))
        assertTrue(lcSh.collides(arc, 100000))
        val seg = Segment(Point(203682188, 124691948), Point(203682188, 140332188))
        assertTrue(arc.collides(seg, 0))
    }

    @Test
    fun collideArcToClosedChainMatchesSegmentScan() {
        val semicircle = Arc(Point(-100, 0), Point(0, 100), Point(100, 0))
        val major = Arc.about(Point(0, 0), Point(-87, -50), Angle(300.0), 0)
        assertTrue(major.sweep.degrees > 180.0)
        assertTrue(major.box.inflated(150).left > -238)
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int) =
            SimplePolygon(polyline(listOf(Point(x0, y0), Point(x1, y0), Point(x1, y1), Point(x0, y1)), closed = true))
        val cases = mutableListOf(
            ChainCase(semicircle.withWidth(4), rect(-10, 102, 10, 110), 0, true),
            ChainCase(semicircle, rect(-10, 105, 10, 110), 5, false),
            ChainCase(major, rect(-239, -10, -238, 10), 150, true),
        )
        for (c in cases) {
            assertFalse(c.chain.contains(c.arc.start))
            var expectedActual = Int.MAX_VALUE
            var expectedLocation = Point.ZERO
            for (i in 0 until c.chain.segmentCount) {
                val part = Contact()
                if (c.arc.collides(c.chain.segment(i), c.clearance, part) && part.distance < expectedActual) {
                    expectedActual = part.distance
                    expectedLocation = part.at
                }
            }
            val expected = expectedActual == 0 || expectedActual < c.clearance
            assertEquals(c.collides, expected)
            val contact = Contact()
            val collided = c.arc.collides(c.chain, c.clearance, contact)
            assertEquals(expected, collided)
            if (expected) {
                assertEquals(expectedActual, contact.distance)
                assertEquals(expectedLocation, contact.at)
            }
        }
    }

    @Test
    fun collideArcToPolygonApproximation() {
        var arc = Arc.about(Point(73843527, 74355869), Point(71713528, 72965869), Angle(-76.36664803), 1000000)
        val arcBuffer = PolygonSet()
        val clearance = (arc.width * 3) / 2
        val polygonApproximationError = Arc.FINE_ERROR
        arcBuffer.addArc(Arc(arc.start, arc.mid, arc.end, arc.width + 2 * clearance), polygonApproximationError, ErrorSide.OUTSIDE)
        assertEquals(1, arcBuffer.outlineCount)
        assertEquals(0, arcBuffer.holeCount(0))
        val arcbbox = arc.box.inflated(clearance * 4)
        val zoneOutline =
            polyline(listOf(arcbbox.origin, Point(arcbbox.right, arcbbox.top), arcbbox.end, Point(arcbbox.left, arcbbox.bottom)), true)
        val zoneFill = PolygonSet()
        zoneFill.addOutline(zoneOutline)
        zoneFill.addHole(arcBuffer.outline(0))
        val contact = Contact()
        val epsilon = polygonApproximationError / 10
        assertTrue(zoneFill.collides(arc, clearance + epsilon, contact))
        assertFalse(zoneFill.collides(arc, clearance - epsilon, contact))
    }

    @Test
    fun arcToPolyline() {
        for (c in arcToPolylineCases) {
            val width = 0
            val accuracy = 100
            val epsilon = 1
            val thisArc = Arc.about(c.geom.centerPoint, c.geom.startPoint, Angle(c.geom.centerAngle), width)
            val chain = thisArc.toPolyline(accuracy)
            assertEquals(c.geom.startPoint, chain[0])
            assertEquals(thisArc.end, chain.last())
            val radius = (c.geom.centerPoint - c.geom.startPoint).length
            assertTrue(arePolylineEndPointsNearCircle(chain, c.geom.centerPoint, radius, accuracy + epsilon))
            assertTrue(arePolylineMidPointsNearCircle(chain, c.geom.centerPoint, radius, accuracy + epsilon))
        }
    }

    @Test
    fun transformShallowArcToPolygon() {
        val buffer = PolygonSet()
        val start = Point(0, 0)
        val end = Point(10000000, 0)
        val mid = Point(5000000, 5)
        val width = 250000
        val error = 5000
        buffer.addArc(Arc(start, mid, end, width), error, ErrorSide.INSIDE)
        assertTrue(buffer.outlineCount >= 1)
        if (buffer.outlineCount > 0) {
            val outline = buffer.outline(0)
            assertTrue(outline.isClosed)
            assertTrue(outline.size >= 3)
            val bbox = outline.box
            assertTrue(bbox.width <= end.x + width * 2)
            assertTrue(bbox.height <= width * 2 + 100)
        }
    }

    @Test
    fun transformVeryShallowArcToPolygon() {
        val buffer = PolygonSet()
        val start = Point(0, 0)
        val end = Point(50000000, 0)
        val mid = Point(25000000, 1)
        val width = 250000
        val error = 5000
        buffer.addArc(Arc(start, mid, end, width), error, ErrorSide.INSIDE)
        assertTrue(buffer.outlineCount >= 1)
        if (buffer.outlineCount > 0) {
            val outline = buffer.outline(0)
            assertTrue(outline.isClosed)
            assertTrue(outline.size >= 3)
        }
    }

    @Test
    fun transformIssue22475ArcToPolygon() {
        val buffer = PolygonSet()
        val start = Point(0, 0)
        val end = Point(1620000, 0)
        val mid = Point(810000, 12960)
        val width = 200000
        val error = 5000
        buffer.addArc(Arc(start, mid, end, width), error, ErrorSide.INSIDE)
        assertTrue(buffer.outlineCount >= 1)
        val outline = buffer.outline(0)
        assertTrue(outline.isClosed)
        assertTrue(outline.size >= 3)
        val bbox = outline.box
        assertTrue(bbox.width <= 3000000, "Polygon width ${bbox.width} is too large (expected ~2020000)")
        assertTrue(bbox.height <= 1000000, "Polygon height ${bbox.height} is too large (expected ~400000)")
    }

    @Test
    fun collideNearlyFlatArcDoesNotOverflow() {
        val start = Point(68208364, -8000)
        val mid = Point(771364, 500000)
        val end = Point(35224335, -7999)
        val width = 1270000
        val arc = Arc(start, mid, end, width)
        assertTrue(arc.radius >= Int.MAX_VALUE.toDouble() / 2.0)
        val testPt = Point(35224298, -5381)
        val contact = Contact()
        arc.collides(testPt, 635000, contact)
        val testSeg = Segment(Point(35224298, -5381), Point(35696364, -32988651))
        arc.collides(testSeg, 635000, contact)
    }

    @Test
    fun degenerateArcCoincidentPoints() {
        val arc = Arc(Point(135674000, 84576744), Point(135673999, 84576744), Point(135673998, 84576744), 100000)
        assertTrue(arc.radius < 10.0)
        val poly = arc.toPolyline(Arc.FINE_ERROR)
        assertTrue(poly.box.width < 1000)
        assertTrue(poly.box.height < 1000)
        assertTrue(arc.length < 1000.0)
    }

    @Test
    fun collinearArcSweepIsNotAFullTurn() {
        val arc = Arc(Point(2275000, 3123714), Point(2275000, 3123715), Point(2275000, 3123720), 127000)
        assertTrue(abs(arc.sweep.degrees) < 1.0)
        assertClose(6.0, arc.length, 1.0)
        val poly = arc.toPolyline(Arc.FINE_ERROR)
        assertTrue(poly.box.width < 10)
        assertTrue(poly.box.height < 10)
    }

    @Test
    fun curvedArcsKeepTheirSweep() {
        val quarter = Arc(Point(1000000, 0), Point(707107, 707107), Point(0, 1000000), 127000)
        assertClose(90.0, quarter.sweep.degrees, 0.01)
        val major = Arc(Point(1000000, 0), Point(-1000000, 0), Point(0, -1000000), 127000)
        assertClose(270.0, major.sweep.degrees, 0.01)
    }

    @Test
    fun calcArcCenterTwoCoincidentStartMid() {
        val start = RealPoint(0.0, 0.0)
        val mid = RealPoint(0.0, 0.0)
        val end = RealPoint(1000.0, 0.0)
        val center = arcCenter(start, mid, end)
        assertClose(500.0, center.x, 1e-9)
        assertTrue(abs(center.y) < 1e-9)
    }

    @Test
    fun calcArcCenterTwoCoincidentMidEnd() {
        val start = RealPoint(-1000.0, 0.0)
        val mid = RealPoint(0.0, 0.0)
        val end = RealPoint(0.0, 0.0)
        val center = arcCenter(start, mid, end)
        assertClose(-500.0, center.x, 1e-9)
        assertTrue(abs(center.y) < 1e-9)
    }

    @Test
    fun calcArcCenterTwoCoincidentStartEnd() {
        val start = RealPoint(0.0, 0.0)
        val mid = RealPoint(1000.0, 0.0)
        val end = RealPoint(0.0, 0.0)
        val center = arcCenter(start, mid, end)
        assertClose(500.0, center.x, 1e-9)
        assertTrue(abs(center.y) < 1e-9)
    }

    @Test
    fun calcArcCenterThreeNearCoincident() {
        val start = RealPoint(100.0, 200.0)
        val mid = RealPoint(101.0, 200.0)
        val end = RealPoint(100.0, 201.0)
        val center = arcCenter(start, mid, end)
        assertClose((start.x + mid.x + end.x) / 3.0, center.x, 1e-9)
        assertClose((start.y + mid.y + end.y) / 3.0, center.y, 1e-9)
    }

    @Test
    fun calcArcCenterThinArcNotDegenerate() {
        val start = RealPoint(0.0, 0.0)
        val mid = RealPoint(10.0, 1.0)
        val end = RealPoint(20.0, 0.0)
        val center = arcCenter(start, mid, end)
        val rs = (center - start).length
        val rm = (center - mid).length
        val re = (center - end).length
        assertTrue(abs(rs - rm) < 1.0)
        assertTrue(abs(rm - re) < 1.0)
        assertTrue(rs > 40.0)
    }

    @Test
    fun calcArcCenterFewUnitArcKeepsItsCircumcircle() {
        val arc = Arc.about(Point(0, 0), Point(5, 0), Angle.QUARTER)
        assertTrue(abs(arc.sweep.degrees) < 180.0)
        assertTrue((arc.center - arc.mid).length > arc.radius / 2.0)
    }

    @Test
    fun calcArcCenterBoardScaleSanity() {
        val r = 50000000.0
        val start = RealPoint(r, 0.0)
        val mid = RealPoint(0.0, r)
        val end = RealPoint(-r, 0.0)
        val center = arcCenter(start, mid, end)
        assertTrue(abs(center.x) < 1.0)
        assertTrue(abs(center.y) < 1.0)
    }

    @Test
    fun calcArcCenterTranslationInvariant() {
        val c0 = RealPoint(18833.0, 51544.24)
        val radius = 150000.0
        val offsets = mutableListOf(0, 100000000, 1000000000, -1000000000)
        var baseCenter = Point.ZERO
        for (off in offsets) {
            val o = Point(off, off)
            val s = arcPoint(c0, radius, 20.0, o)
            val m = arcPoint(c0, radius, 60.0, o)
            val e = arcPoint(c0, radius, 100.0, o)
            val center = arcCenter(s, m, e)
            val exact = exactCircumcenter(s, m, e)
            val dcenter = arcCenter(s.toReal(), m.toReal(), e.toReal())
            assertTrue(abs(center.x.toDouble() - exact.x) <= 1.5)
            assertTrue(abs(center.y.toDouble() - exact.y) <= 1.5)
            val rs = (dcenter - s.toReal()).length
            val re = (dcenter - e.toReal()).length
            assertTrue(abs(rs - re) <= 1.0)
            if (off == 0) {
                baseCenter = center
            } else {
                assertTrue((center - o - baseCenter).length <= 1.5)
            }
        }
    }

    @Test
    fun calcArcCenterFarFromOrigin() {
        val s = Point(1000000000, 1000000000)
        val m = Point(1000000010, 1000000000)
        val e = Point(1000000000, 1000000010)
        assertEquals(Point(1000000005, 1000000005), arcCenter(s, m, e))
        assertEquals(RealPoint(1000000005.0, 1000000005.0), arcCenter(s.toReal(), m.toReal(), e.toReal()))
    }

    @Test
    fun calcArcCenterSnapsToGridWhenRadiiAgree() {
        val c = Point(1000000, 2000000)
        val s = c + Point(250000, 0)
        val m = c + Point(150000, 200001)
        val e = c + Point(-150000, 200000)
        val exact = exactCircumcenter(s, m, e)
        assertTrue(abs(exact.x - c.x) + abs(exact.y - c.y) > 1.0)
        assertEquals(c, arcCenter(s, m, e))
        assertEquals(c.toReal(), arcCenter(s.toReal(), m.toReal(), e.toReal()))
    }

    @Test
    fun calcArcCenterKeepsExactWhenSnapBreaksRadii() {
        val s = Point(0, 0)
        val m = Point(10, 0)
        val e = Point(0, 10)
        assertEquals(Point(5, 5), arcCenter(s, m, e))
    }

    @Test
    fun calcArcCenterFromAngleNearHalfTurn() {
        val start = RealPoint(0.0, 0.0)
        val end = RealPoint(1.0e9, 0.0)
        val angle = Angle(179.999999)
        val center = arcCenter(start, end, angle)
        val half = angle.radians / 2.0
        val offset = 5.0e8 * cos(half) / sin(half)
        assertTrue(abs(center.x - 5.0e8) <= 1e-3)
        assertTrue(abs(abs(center.y) - offset) <= 0.1)
    }

    @Test
    fun calcArcCenterRoundsOnceNearHalf() {
        val s = Point(-2123435277, -1114039370)
        val m = Point(-1828331619, -517415848)
        val e = Point(2011509719, -1246150838)
        assertEquals(Point(-74371215, -1756259108), arcCenter(s, m, e))
    }

    @Test
    fun getClearanceAgainstSegment() {
        val arc = Arc.about(Point(0, 0), Point(1000000, 0), Angle.QUARTER, 50000)
        val seg = ThickSegment(Point(2000000, 0), Point(2000000, 0), 50000)
        assertEquals(1000000 - 25000 - 25000, arc.clearanceTo(seg))
        assertEquals(1000000 - 25000 - 25000, seg.clearanceTo(arc))
    }

    @Test
    fun getClearanceBeyondCutoff() {
        val a = ThickSegment(Point(0, 0), Point(0, 0))
        val b = ThickSegment(Point(1500000000, 0), Point(1500000000, 0))
        assertEquals(Int.MAX_VALUE, a.clearanceTo(b))
    }

    @Test
    fun collideArcInsideSolidRectangle() {
        val rect = Rectangle(Point(-1000000, -1000000), Point(2000000, 2000000))
        val arc = Arc(Point(-250000, 0), Point(0, 250000), Point(250000, 0), 200000)
        val contact = Contact()
        assertTrue(arc.collides(rect, 200000, contact))
        assertEquals(0, contact.distance)
        assertTrue(rect.collides(arc, 200000))
    }

    @Test
    fun collideRectangleInsideArcStroke() {
        val arc = Arc(Point(-250000, 0), Point(0, 250000), Point(250000, 0), 200000)
        for (radius in mutableListOf(200000, 300000)) {
            val rect = Rectangle(Point(-10000, radius - 10000), Point(10000, radius + 10000))
            val contact = Contact()
            assertTrue(arc.collides(rect, 0, contact))
            assertEquals(0, contact.distance)
            assertTrue(rect.collides(arc, 0))
        }
    }
}

private class ArcAngles(val center: Double, val start: Double, val end: Double)

private class ArcProperties(
    val centerPoint: Point,
    val startPoint: Point,
    val endPoint: Point,
    val angles: ArcAngles,
    val radius: Int,
    val bbox: Box,
)

private fun checkArcGeom(arc: Arc, props: ArcProperties, synErrIU: Int = 1) {
    val angleTolDeg = 2.0
    val posTol = 1
    assertNear(props.startPoint, arc.start, posTol)
    assertNear(props.endPoint, arc.end, posTol)
    assertNear(props.centerPoint, arc.center, synErrIU)
    assertTrue(abs((Angle(arc.sweep.degrees) - Angle(props.angles.center)).normalized180().degrees) <= angleTolDeg)
    assertTrue(abs((Angle(arc.startAngle.degrees) - Angle(props.angles.start)).normalized180().degrees) <= angleTolDeg)
    assertTrue(abs((Angle(arc.endAngle.degrees) - Angle(props.angles.end)).normalized180().degrees) <= angleTolDeg)
    assertTrue(abs(arc.radius - props.radius) <= synErrIU)
    assertTrue(arc.startAngle.degrees >= 0.0)
    assertTrue(arc.startAngle.degrees <= 360.0)
    assertTrue(arc.endAngle.degrees >= 0.0)
    assertTrue(arc.endAngle.degrees <= 360.0)
    assertTrue(arc.sweep.degrees >= -360.0)
    assertTrue(arc.sweep.degrees <= 360.0)
    val chord = arc.chord
    assertNear(props.startPoint, chord.a, posTol)
    assertNear(props.endPoint, chord.b, posTol)
    assertTrue(arc.isSolid)
    assertNear(props.bbox.origin, arc.box.origin, posTol)
    assertNear(props.bbox.end, arc.box.end, posTol)
}

private fun checkArc(arc: Arc, props: ArcProperties, synErrIU: Int = 1) {
    checkArcGeom(arc, props, synErrIU)
}

private class ArcStartMidEnd(val startPoint: Point, val midPoint: Point, val endPoint: Point)

private class ArcSmeCase(val caseName: String, val geom: ArcStartMidEnd, val width: Int, val properties: ArcProperties)

private val arcSmeCases = mutableListOf(
    ArcSmeCase(
        "S(-100,0), M(0,100), E(100,0)",
        ArcStartMidEnd(Point(-100, 0), Point(0, 100), Point(100, 0)),
        0,
        ArcProperties(Point(0, 0), Point(-100, 0), Point(100, 0), ArcAngles(180.0, 180.0, 0.0), 100, Box.ofSize(Point(-100, 0), 200, 100)),
    ),
    ArcSmeCase(
        "S(100,0), M(0,100), E(-100,0) (reversed)",
        ArcStartMidEnd(Point(100, 0), Point(0, 100), Point(-100, 0)),
        0,
        ArcProperties(Point(0, 0), Point(100, 0), Point(-100, 0), ArcAngles(-180.0, 0.0, 180.0), 100, Box.ofSize(Point(-100, 0), 200, 100)),
    ),
    ArcSmeCase(
        "S(100,0), M(-100,0), E(0,100) (bad midpoint)",
        ArcStartMidEnd(Point(100, 0), Point(-100, 0), Point(0, 100)),
        0,
        ArcProperties(
            Point(0, 0),
            Point(100, 0),
            Point(0, 100),
            ArcAngles(-270.0, 0.0, 90.0),
            100,
            Box.ofSize(Point(-100, -100), 200, 200),
        ),
    ),
)

private class ArcCentrePtAngle(val centerPoint: Point, val startPoint: Point, val centerAngle: Double)

private class ArcCpaCase(val caseName: String, val geom: ArcCentrePtAngle, val width: Int, val properties: ArcProperties)

private val arcCases = mutableListOf(
    ArcCpaCase(
        "C(0,0) 114 + 360 degree",
        ArcCentrePtAngle(Point(0, 0), Point(-306451, 687368), 360.0),
        0,
        ArcProperties(
            Point(0, 0),
            Point(-306451, 687368),
            Point(-306451, 687368),
            ArcAngles(360.0, 113.95929, 113.95929),
            752587,
            Box.ofSize(Point(-752587, -752587), 1505174, 1505174),
        ),
    ),
    ArcCpaCase(
        "C(0,0) 180 + 360 degree",
        ArcCentrePtAngle(Point(0, 0), Point(-100, 0), 360.0),
        0,
        ArcProperties(
            Point(0, 0),
            Point(-100, 0),
            Point(-100, 0),
            ArcAngles(360.0, 180.0, 180.0),
            100,
            Box.ofSize(Point(-100, -100), 200, 200),
        ),
    ),
    ArcCpaCase(
        "C(0,0) 180 + 90 degree",
        ArcCentrePtAngle(Point(0, 0), Point(-100, 0), 90.0),
        0,
        ArcProperties(
            Point(0, 0),
            Point(-100, 0),
            Point(0, -100),
            ArcAngles(90.0, 180.0, 270.0),
            100,
            Box.ofSize(Point(-100, -100), 100, 100),
        ),
    ),
    ArcCpaCase(
        "C(100,200)  0 - 30 degree",
        ArcCentrePtAngle(Point(100, 200), Point(300, 200), -30.0),
        0,
        ArcProperties(
            Point(100, 200),
            Point(300, 200),
            Point(273, 100),
            ArcAngles(-30.0, 0.0, 330.0),
            200,
            Box.ofSize(Point(273, 100), 27, 100),
        ),
    ),
    ArcCpaCase(
        "C(0,0) 30 + 120 degree",
        ArcCentrePtAngle(Point(0, 0), Point(17320, 10000), 120.0),
        0,
        ArcProperties(
            Point(0, 0),
            Point(17320, 10000),
            Point(-17320, 10000),
            ArcAngles(120.0, 30.0, 150.0),
            20000,
            Box.ofSize(
                Point(-17320, 10000),
                17320 * 2,
                10000,
            ),
        ),
    ),
    ArcCpaCase(
        "C(0,0) 150 + 240 degree",
        ArcCentrePtAngle(Point(0, 0), Point(-17320, 10000), 240.0),
        0,
        ArcProperties(
            Point(0, 0),
            Point(-17320, 10000),
            Point(17320, 10000),
            ArcAngles(240.0, 150.0, 30.0),
            20000,
            Box.ofSize(Point(-20000, -20000), 40000, 30000),
        ),
    ),
    ArcCpaCase(
        "C(0,0) 30 - 300 degree",
        ArcCentrePtAngle(Point(0, 0), Point(17320, 10000), -240.0),
        0,
        ArcProperties(
            Point(0, 0),
            Point(17320, 10000),
            Point(-17320, 10000),
            ArcAngles(-240.0, 30.0, 150.0),
            20000,
            Box.ofSize(Point(-20000, -20000), 40000, 30000),
        ),
    ),
)

private class ArcTanTanRadius(val segment1: Segment, val segment2: Segment, val radius: Int)

private class ArcTtrCase(val caseName: String, val geom: ArcTanTanRadius, val width: Int, val properties: ArcProperties)

private val arcTtrCases = mutableListOf(
    ArcTtrCase(
        "90 degree segments intersecting",
        ArcTanTanRadius(Segment(0, 0, 0, 1000), Segment(0, 0, 1000, 0), 1000),
        0,
        ArcProperties(
            Point(1000, 1000),
            Point(0, 1000),
            Point(1000, 0),
            ArcAngles(90.0, 180.0, 270.0),
            1000,
            Box.ofSize(Point(0, 0), 1000, 1000),
        ),
    ),
    ArcTtrCase(
        "45 degree segments intersecting",
        ArcTanTanRadius(Segment(0, 0, 0, 1000), Segment(0, 0, 1000, 1000), 1000),
        0,
        ArcProperties(
            Point(1000, 2414),
            Point(0, 2414),
            Point(1707, 1707),
            ArcAngles(135.0, 180.0, 315.0),
            1000,
            Box.ofSize(Point(0, 1414), 1707, 1000),
        ),
    ),
    ArcTtrCase(
        "135 degree segments intersecting",
        ArcTanTanRadius(Segment(0, 0, 0, 1000), Segment(0, 0, 1000, -1000), 1000),
        0,
        ArcProperties(
            Point(1000, 414),
            Point(0, 414),
            Point(293, -293),
            ArcAngles(45.0, 180.0, 225.0),
            1000,
            Box.ofSize(Point(0, -293), 293, 707),
        ),
    ),
)

private class ArcStartEndCenter(val start: Point, val end: Point, val center: Point)

private class ArcSecCase(val caseName: String, val geom: ArcStartEndCenter, val clockwise: Boolean, val expectedMid: Point)

private val arcSecCases = mutableListOf(
    ArcSecCase("180 deg, clockwise", ArcStartEndCenter(Point(100, 0), Point(0, 0), Point(50, 0)), true, Point(50, -50)),
    ArcSecCase("180 deg, anticlockwise", ArcStartEndCenter(Point(100, 0), Point(0, 0), Point(50, 0)), false, Point(50, 50)),
    ArcSecCase("180 deg flipped, clockwise", ArcStartEndCenter(Point(0, 0), Point(100, 0), Point(50, 0)), true, Point(50, 50)),
    ArcSecCase("180 deg flipped, anticlockwise", ArcStartEndCenter(Point(0, 0), Point(100, 0), Point(50, 0)), false, Point(50, -50)),
    ArcSecCase("90 deg, clockwise", ArcStartEndCenter(Point(-100, 0), Point(0, 100), Point(0, 0)), true, Point(-71, 71)),
    ArcSecCase("90 deg, anticlockwise", ArcStartEndCenter(Point(-100, 0), Point(0, 100), Point(0, 0)), false, Point(71, -71)),
)

private class ArcCicleCollideCase(
    val caseName: String,
    val geom: ArcStartMidEnd,
    val arcClearance: Int,
    val circle: Disc,
    val expResult: Boolean,
    val expDistance: Int,
)

private val arcCircleCollideCases = mutableListOf(
    ArcCicleCollideCase(
        " Issue 20336, large arc",
        ArcStartMidEnd(Point(183000000, 65710001), Point(150496913, 147587363), Point(116291153, 66406583)),
        2000000 / 2,
        Disc(Point(116300000, 133100000), 300000),
        true,
        53319,
    ),
)

private class ArcPtCollideCase(
    val caseName: String,
    val geom: ArcCentrePtAngle,
    val arcClearance: Int,
    val point: Point,
    val expResult: Boolean,
    val expDistance: Int,
)

private val arcPtCollideCases = mutableListOf(
    ArcPtCollideCase(" 270deg, 0 cl, 0   deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 0, Point(100, 0), true, 0),
    ArcPtCollideCase(" 270deg, 0 cl, 90  deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 0, Point(0, 100), true, 0),
    ArcPtCollideCase(" 270deg, 0 cl, 180 deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 0, Point(-100, 0), true, 0),
    ArcPtCollideCase(" 270deg, 0 cl, 270 deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 0, Point(0, -100), true, 0),
    ArcPtCollideCase(" 270deg, 0 cl, 45  deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 0, Point(71, 71), true, 0),
    ArcPtCollideCase(" 270deg, 0 cl, -45 deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 0, Point(71, -71), false, -1),
    ArcPtCollideCase("-270deg, 0 cl, 0   deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), -270.0), 0, Point(100, 0), true, 0),
    ArcPtCollideCase("-270deg, 0 cl, 90  deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), -270.0), 0, Point(0, 100), true, 0),
    ArcPtCollideCase("-270deg, 0 cl, 180 deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), -270.0), 0, Point(-100, 0), true, 0),
    ArcPtCollideCase("-270deg, 0 cl, 270 deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), -270.0), 0, Point(0, -100), true, 0),
    ArcPtCollideCase("-270deg, 0 cl, 45  deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), -270.0), 0, Point(71, 71), false, -1),
    ArcPtCollideCase("-270deg, 0 cl, -45 deg    ", ArcCentrePtAngle(Point(0, 0), Point(100, 0), -270.0), 0, Point(71, -71), true, 0),
    ArcPtCollideCase(" 270deg, 5 cl, 0   deg, 5 pos X", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(105, 0), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 0  deg, 5 pos Y", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(100, -5), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 90  deg, 5 pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(0, 105), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 180 deg, 5 pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(-105, 0), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 270 deg, 5 pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(0, -105), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 0   deg, 5 neg", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(105, 0), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 90  deg, 5 neg", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(0, 105), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 180 deg, 5 neg", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(-105, 0), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 270 deg, 5 neg", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(0, -105), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, 45  deg, 5 pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(74, 75), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, -45 deg, 5 pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(74, -75), false, -1),
    ArcPtCollideCase(" 270deg, 5 cl, 45  deg, 5 neg", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(67, 67), true, 5),
    ArcPtCollideCase(" 270deg, 5 cl, -45 deg, 5 neg", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 5, Point(67, -67), false, -1),
    ArcPtCollideCase(" 270deg, 4 cl, 0   deg pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 4, Point(105, 0), false, -1),
    ArcPtCollideCase(" 270deg, 4 cl, 90  deg pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 4, Point(0, 105), false, -1),
    ArcPtCollideCase(" 270deg, 4 cl, 180 deg pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 4, Point(-105, 0), false, -1),
    ArcPtCollideCase(" 270deg, 4 cl, 270 deg pos", ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0), 4, Point(0, -105), false, -1),
    ArcPtCollideCase("  90deg, 0 cl,   0 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0), 0, Point(71, -71), true, 0),
    ArcPtCollideCase("  90deg, 0 cl,  45 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0), 0, Point(100, 0), true, 0),
    ArcPtCollideCase("  90deg, 0 cl,  90 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0), 0, Point(71, 71), true, 0),
    ArcPtCollideCase("  90deg, 0 cl, 135 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0), 0, Point(0, -100), false, -1),
    ArcPtCollideCase("  90deg, 0 cl, -45 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0), 0, Point(0, 100), false, -1),
    ArcPtCollideCase(" -90deg, 0 cl,   0 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, 71), -90.0), 0, Point(71, -71), true, 0),
    ArcPtCollideCase(" -90deg, 0 cl,  45 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, 71), -90.0), 0, Point(100, 0), true, 0),
    ArcPtCollideCase(" -90deg, 0 cl,  90 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, 71), -90.0), 0, Point(71, 71), true, 0),
    ArcPtCollideCase(" -90deg, 0 cl, 135 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, 71), -90.0), 0, Point(0, -100), false, -1),
    ArcPtCollideCase(" -90deg, 0 cl, -45 deg    ", ArcCentrePtAngle(Point(0, 0), Point(71, 71), -90.0), 0, Point(0, 100), false, -1),
    ArcPtCollideCase(
        "issue 11358 collide",
        ArcCentrePtAngle(Point(119888000, 60452000), Point(120904000, 60452000), 360.0),
        0,
        Point(120395500, 59571830),
        true,
        0,
    ),
    ArcPtCollideCase(
        "issue 11358 dist",
        ArcCentrePtAngle(Point(119888000, 60452000), Point(120904000, 60452000), 360.0),
        100,
        Point(118872050, 60452000),
        true,
        50,
    ),
)

private class ArcHit(val result: Boolean, val distance: Int, val point: Point)

private class ArcSegCollideCase(
    val caseName: String,
    val geom: ArcCentrePtAngle,
    val arcClearance: Int,
    val seg: Segment,
    val expected: ArcHit,
)

private val arcSegCollideCases = mutableListOf(
    ArcSegCollideCase(
        "0   deg    ",
        ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0),
        0,
        Segment(Point(100, 0), Point(50, 0)),
        ArcHit(true, 0, Point(100, 0)),
    ),
    ArcSegCollideCase(
        "90  deg    ",
        ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0),
        0,
        Segment(Point(0, 100), Point(0, 50)),
        ArcHit(true, 0, Point(0, 100)),
    ),
    ArcSegCollideCase(
        "180 deg    ",
        ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0),
        0,
        Segment(Point(-100, 0), Point(-50, 0)),
        ArcHit(true, 0, Point(-100, 0)),
    ),
    ArcSegCollideCase(
        "270 deg    ",
        ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0),
        0,
        Segment(Point(0, -100), Point(0, -50)),
        ArcHit(true, 0, Point(0, -100)),
    ),
    ArcSegCollideCase(
        "45  deg    ",
        ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0),
        0,
        Segment(Point(71, 71), Point(35, 35)),
        ArcHit(true, 0, Point(70, 70)),
    ),
    ArcSegCollideCase(
        "-45 deg    ",
        ArcCentrePtAngle(Point(0, 0), Point(100, 0), 270.0),
        0,
        Segment(Point(71, -71), Point(35, -35)),
        ArcHit(false, -1, Point(0, 0)),
    ),
    ArcSegCollideCase(
        "seg inside arc start",
        ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0),
        10,
        Segment(Point(90, 0), Point(-35, 0)),
        ArcHit(true, 10, Point(100, 0)),
    ),
    ArcSegCollideCase(
        "seg inside arc end",
        ArcCentrePtAngle(Point(0, 0), Point(71, -71), 90.0),
        10,
        Segment(Point(-35, 0), Point(90, 0)),
        ArcHit(true, 10, Point(100, 0)),
    ),
    ArcSegCollideCase(
        "large diameter arc",
        ArcCentrePtAngle(Point(172367922, 82282076), Point(162530000, 92120000), -45.0),
        433300,
        Segment(Point(162096732, 92331236), Point(162096732, 78253268)),
        ArcHit(true, 433268, Point(162530000, 92120000)),
    ),
    ArcSegCollideCase(
        "upside down collide",
        ArcCentrePtAngle(Point(26250000, 16520000), Point(28360000, 16520000), 90.0),
        0,
        Segment(Point(27545249, 18303444), Point(27545249, 18114500)),
        ArcHit(true, 0, Point(27545249, 18185662)),
    ),
)

private class ArcDataMm(
    val centerX: Double,
    val centerY: Double,
    val startX: Double,
    val startY: Double,
    val centerAngle: Double,
    val width: Double,
) {
    val arc: Arc get() {
        fun units(millimetres: Double) = (millimetres * 1e6).rounded()
        return Arc.about(Point(units(centerX), units(centerY)), Point(units(startX), units(startY)), Angle(centerAngle), units(width))
    }
}

private class ArcArcCollideCase(
    val caseName: String,
    val arc1: ArcDataMm,
    val arc2: ArcDataMm,
    val clearance: Double,
    val expResult: Boolean,
)

private val arcArcCollideCases = mutableListOf(
    ArcArcCollideCase(
        "case 1: No intersection",
        ArcDataMm(73.843527, 74.355869, 71.713528, 72.965869, -76.36664803, 0.2),
        ArcDataMm(71.236473, 74.704131, 73.366472, 76.094131, -76.36664803, 0.2),
        0.0,
        false,
    ),
    ArcArcCollideCase(
        "case 2: No intersection",
        ArcDataMm(82.542335, 74.825975, 80.413528, 73.435869, -76.4, 0.2),
        ArcDataMm(76.491192, 73.839894, 78.619999, 75.23, -76.4, 0.2),
        0.0,
        false,
    ),
    ArcArcCollideCase(
        "case 3: No intersection",
        ArcDataMm(89.318807, 74.810106, 87.19, 73.42, -76.4, 0.2),
        ArcDataMm(87.045667, 74.632941, 88.826472, 75.794131, -267.9, 0.2),
        0.0,
        false,
    ),
    ArcArcCollideCase(
        "case 4: Co-centered not intersecting",
        ArcDataMm(94.665667, 73.772941, 96.446472, 74.934131, -267.9, 0.2),
        ArcDataMm(94.665667, 73.772941, 93.6551, 73.025482, -255.5, 0.2),
        0.0,
        false,
    ),
    ArcArcCollideCase(
        "case 5: Not intersecting, but end points very close",
        ArcDataMm(72.915251, 80.493054, 73.570159, 81.257692, -260.5, 0.2),
        ArcDataMm(73.063537, 82.295989, 71.968628, 81.581351, -255.5, 0.2),
        0.0,
        false,
    ),
    ArcArcCollideCase(
        "case 6: Coincident centers, colliding due to arc thickness",
        ArcDataMm(79.279991, 80.67988, 80.3749, 81.394518, -255.5, 0.3),
        ArcDataMm(79.279991, 80.67988, 80.3749, 81.694518, -255.5, 0.3),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 7: Single intersection",
        ArcDataMm(88.495265, 81.766089, 90.090174, 82.867869, -255.5, 0.2),
        ArcDataMm(86.995265, 81.387966, 89.090174, 82.876887, -255.5, 0.2),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 8: Double intersection",
        ArcDataMm(96.149734, 81.792126, 94.99, 83.37, -347.2, 0.2),
        ArcDataMm(94.857156, 81.240589, 95.91, 83.9, -288.5, 0.2),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 9: Endpoints within arc width",
        ArcDataMm(72.915251, 86.493054, 73.970159, 87.257692, -260.5, 0.2),
        ArcDataMm(73.063537, 88.295989, 71.968628, 87.581351, -255.5, 0.2),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 10: Endpoints close, outside, no collision",
        ArcDataMm(78.915251, 86.393054, 79.970159, 87.157692, 99.5, 0.2),
        ArcDataMm(79.063537, 88.295989, 77.968628, 87.581351, -255.5, 0.2),
        0.0,
        false,
    ),
    ArcArcCollideCase(
        "case 11: Endpoints close, inside, collision due to arc width",
        ArcDataMm(85.915251, 86.993054, 86.970159, 87.757692, 99.5, 0.2),
        ArcDataMm(86.063537, 88.295989, 84.968628, 87.581351, -255.5, 0.2),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 12: Simulated differential pair length-tuning",
        ArcDataMm(94.6551, 88.296, 95.6551, 88.296, 90.0, 0.1),
        ArcDataMm(94.6551, 88.296, 95.8551, 88.296, 90.0, 0.1),
        0.1,
        false,
    ),
    ArcArcCollideCase(
        "case 13: One arc fully enclosed in other, non-concentric",
        ArcDataMm(73.77532, 93.413654, 75.70532, 93.883054, 60.0, 0.1),
        ArcDataMm(73.86532, 93.393054, 75.86532, 93.393054, 90.0, 0.3),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 14: One arc fully enclosed in other, concentric",
        ArcDataMm(79.87532, 93.413654, 81.64532, 94.113054, 60.0, 0.1),
        ArcDataMm(79.87532, 93.413654, 81.86532, 93.393054, 90.0, 0.3),
        0.0,
        true,
    ),
    ArcArcCollideCase(
        "case 15: Arcs separated by clearance",
        ArcDataMm(303.7615, 149.9252, 303.695968, 149.925237, 90.0262, 0.065),
        ArcDataMm(303.6345, 149.2637, 303.634523, 148.85619, 89.9957, 0.065),
        0.15,
        false,
    ),
)

private class ArcToPolylineCase(val caseName: String, val geom: ArcCentrePtAngle)

private fun arePolylineEndPointsNearCircle(polyline: Polyline, centre: Point, rad: Int, tolerance: Int): Boolean {
    val points = mutableListOf<Point>()
    for (i in 0 until polyline.size) {
        points.add(polyline[i])
    }
    return points.all { abs((it - centre).length - rad) <= tolerance }
}

private fun arePolylineMidPointsNearCircle(polyline: Polyline, centre: Point, rad: Int, tolerance: Int): Boolean {
    val points = mutableListOf<Point>()
    for (i in 0 until polyline.size - 1) {
        val midPt = (polyline[i] + polyline[i + 1]) / 2
        points.add(midPt)
    }
    return points.all { abs((it - centre).length - rad) <= tolerance }
}

private val arcToPolylineCases = mutableListOf(
    ArcToPolylineCase("Zero rad", ArcCentrePtAngle(Point(0, 0), Point(0, 0), 180.0)),
    ArcToPolylineCase("Semicircle", ArcCentrePtAngle(Point(0, 0), Point(-1000000, 0), 180.0)),
    ArcToPolylineCase("Extremely small semicircle", ArcCentrePtAngle(Point(0, 0), Point(-1000, 0), -180.0)),
    ArcToPolylineCase("Non-round geometry", ArcCentrePtAngle(Point(0, 0), Point(1234567, 0), 42.22)),
)

private fun exactCircumcenter(s: Point, m: Point, e: Point): RealPoint {
    val bx = m.x.toDouble() - s.x
    val by = m.y.toDouble() - s.y
    val cx = e.x.toDouble() - s.x
    val cy = e.y.toDouble() - s.y
    val b2 = bx * bx + by * by
    val c2 = cx * cx + cy * cy
    val d = 2.0 * (bx * cy - by * cx)
    return RealPoint(s.x + (b2 * cy - c2 * by) / d, s.y + (c2 * bx - b2 * cx) / d)
}

private fun arcPoint(center: RealPoint, radius: Double, degrees: Double, offset: Point): Point {
    val a = degrees * PI / 180.0
    return Point((center.x + radius * cos(a)).rounded() + offset.x, (center.y + radius * sin(a)).rounded() + offset.y)
}

private class ChainCase(val arc: Arc, val chain: SimplePolygon, val clearance: Int, val collides: Boolean)
