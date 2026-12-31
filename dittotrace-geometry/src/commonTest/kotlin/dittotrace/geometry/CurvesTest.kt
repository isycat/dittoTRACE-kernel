package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CurvesTest {
    @Test
    fun crossingGeometryReportsNoSpecialContact() {
        val contact = contactOf(Segment(Point(0, 0), Point(100, 0)), Segment(Point(50, -50), Point(50, 50)))
        assertFalse(contact.isTangent)
        assertFalse(contact.isOverlapping)
    }

    @Test
    fun collinearSegmentsSharingAnExtentOverlap() {
        val contact = contactOf(Segment(Point(0, 0), Point(100, 0)), Segment(Point(20, 0), Point(80, 0)))
        assertTrue(contact.isOverlapping)
        assertFalse(contact.isTangent)
    }

    @Test
    fun segmentsWithoutASharedExtentDoNotOverlap() {
        val source = Segment(Point(0, 0), Point(100, 0))
        assertFalse(contactOf(source, Segment(Point(100, 0), Point(200, 0))).isOverlapping)
        assertFalse(contactOf(source, Segment(Point(200, 0), Point(300, 0))).isOverlapping)
        assertFalse(contactOf(source, Segment(Point(0, 10), Point(100, 10))).isOverlapping)
    }

    @Test
    fun segmentGrazingACircleIsTangent() {
        val source = Segment(Point(0, 0), Point(100, 0))
        assertTrue(contactOf(source, Circle(Point(50, 50), 50)).isTangent)
        assertFalse(contactOf(Segment(Point(0, 25), Point(100, 25)), Circle(Point(50, 50), 50)).isTangent)
        assertFalse(contactOf(source, Circle(Point(500, 50), 50)).isTangent)
    }

    @Test
    fun segmentGrazingAnArcIsTangentOnlyWhereTheArcRuns() {
        val touching = Arc(Point(0, 100), Point(50, 50), Point(100, 100))
        val awayFromTouch = Arc(Point(100, 100), Point(50, 150), Point(0, 100))
        assertTrue(contactOf(Segment(Point(0, 50), Point(100, 50)), touching).isTangent)
        assertFalse(contactOf(Segment(Point(0, 50), Point(100, 50)), awayFromTouch).isTangent)
    }

    @Test
    fun tangentCirclesReportTangency() {
        assertTrue(contactOf(Circle(Point(0, 0), 50), Circle(Point(100, 0), 50)).isTangent)
        assertFalse(contactOf(Circle(Point(0, 0), 50), Circle(Point(80, 0), 50)).isTangent)
        assertFalse(contactOf(Circle(Point(0, 0), 50), Circle(Point(500, 0), 50)).isTangent)
    }

    @Test
    fun arcsOnACommonCircleOverlapOnlyWhenTheirSweepsDo() {
        val first = Arc(Point(100, 0), Point(80, 60), Point(60, 80))
        val overlapping = Arc(Point(80, 60), Point(60, 80), Point(0, 100))
        val touchingAtOneEnd = Arc(Point(60, 80), Point(0, 100), Point(-60, 80))
        assertTrue(contactOf(first, overlapping).isOverlapping)
        assertFalse(contactOf(first, touchingAtOneEnd).isOverlapping)
    }

    @Test
    fun contactAccumulatesAcrossVisits() {
        val contact = CurveContact()
        val source = Segment(Point(0, 0), Point(100, 0))
        source.meetings(Segment(Point(50, -50), Point(50, 50)), contact)
        assertFalse(contact.isOverlapping)
        source.meetings(Segment(Point(20, 0), Point(80, 0)), contact)
        assertTrue(contact.isOverlapping)
    }
}

private fun contactOf(a: Curve, b: Curve) = CurveContact().also { a.meetings(b, it) }
