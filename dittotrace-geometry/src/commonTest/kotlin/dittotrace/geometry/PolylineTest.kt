package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PolylineTest {
    private val shapes = SlcCases()
    private val circle1Arc = shapes.circle1Arc
    private val circle2Arcs = shapes.circle2Arcs
    private val arcsCoincidentClosed = shapes.arcsCoincidentClosed
    private val arcsCoincident = shapes.arcsCoincident
    private val arcsIndependent = shapes.arcsIndependent
    private val duplicateArcs = shapes.duplicateArcs
    private val arcAndPoint = shapes.arcAndPoint
    private val arcsAndSegMixed = shapes.arcsAndSegMixed
    private val emptyChain = shapes.emptyChain
    private val onePoint = shapes.onePoint
    private val twoPoints = shapes.twoPoints
    private val threePoints = shapes.threePoints
    private val segAndArcCoincident = shapes.segAndArcCoincident

    @Test
    fun clipperConstructorCase1() {
        val points = mutableListOf(
            Point(125663951, 120099260),
            Point(125388111, 120170850),
            Point(125124975, 120280270),
            Point(124879705, 120425376),
            Point(124657110, 120603322),
            Point(124461556, 120810617),
            Point(124296876, 121043198),
            Point(124166301, 121296503),
            Point(124072391, 121565564),
            Point(124016988, 121845106),
            Point(124001177, 122129646),
            Point(124025270, 122413605),
            Point(124088794, 122691414),
            Point(124190502, 122957625),
            Point(124328401, 123207018),
            Point(124499787, 123434703),
            Point(124598846, 123537154),
            Point(127171000, 123786000),
            Point(127287862, 123704439),
            Point(127499716, 123513831),
            Point(127682866, 123295498),
            Point(127833720, 123053722),
            Point(127949321, 122793242),
            Point(128027402, 122519168),
            Point(128066430, 122236874),
            Point(128065642, 121951896),
            Point(128025053, 121669823),
            Point(127945457, 121396185),
            Point(127828417, 121136349),
            Point(127676227, 120895410),
            Point(127491873, 120678094),
            Point(127278968, 120488661),
            Point(127041689, 120330827),
            Point(126784688, 120207687),
            Point(126513005, 120121655),
            Point(126231968, 120074419),
            Point(125947087, 120066905),
        )
        val arc = Arc(Point(127171000, 123786000), Point(126231718, 120077003), Point(124598846, 123537154))
        val noArcs = IntArray(points.size) { Polyline.NO_ARC }
        val clipper2chain = Polyline.ofMarked(PointList.of(points), IntArray(points.size), noArcs, listOf(arc))
        assertTrue(clipper2chain.areArcsInPlace())
        assertEquals(37, clipper2chain.size)
        assertEquals(1, clipper2chain.arcs.size)
        assertEquals(2, clipper2chain.shapeCount)
        assertTrue(clipper2chain.isClosed)
    }

    @Test
    fun arcToPolyline() {
        val baseChain = polyline(listOf(Point(0, 0), Point(0, 1000), Point(1000, 0)))
        val chainInsert = polyline(listOf(Point(0, 1500), Point(1500, 1500), Point(1500, 0)))
        val arcInsert1 = Polyline(Arc.about(Point(0, -100), Point(0, -200), Angle.HALF), false)
        val arcInsert2 = Polyline(Arc.about(Point(0, 500), Point(0, 400), Angle.HALF), false)
        assertTrue(baseChain.areArcsInPlace())
        assertTrue(arcInsert1.areArcsInPlace())
        assertTrue(arcInsert2.areArcsInPlace())
        baseChain.insert(0, Arc.about(Point(0, -100), Point(0, -200), Angle.HALF), Arc.FINE_ERROR)
        assertTrue(baseChain.areArcsInPlace())
        baseChain.replace(0, 2, chainInsert)
        assertTrue(baseChain.areArcsInPlace())
    }

    @Test
    fun arcToPolylineLargeCoords() {
        val baseChain = polyline(listOf(Point(0, 0), Point(0, 100000), Point(100000, 0)))
        val chainInsert = polyline(listOf(Point(0, 1500000), Point(1500000, 1500000), Point(1500000, 0)))
        baseChain.add(Arc.about(Point(200000, 0), Point(300000, 100000), Angle.HALF), Arc.FINE_ERROR)
        assertTrue(baseChain.areArcsInPlace())
        assertEquals(11, baseChain.size)
        baseChain.insert(9, Point(250000, 0))
        assertTrue(baseChain.areArcsInPlace())
        assertEquals(12, baseChain.size)
        assertEquals(2, baseChain.arcs.size)
        baseChain.replace(5, 6, chainInsert)
        assertTrue(baseChain.areArcsInPlace())
        assertEquals(13, baseChain.size)
        assertEquals(3, baseChain.arcs.size)
        baseChain.replace(4, 6, Point(550000, 0))
        assertTrue(baseChain.areArcsInPlace())
        assertEquals(11, baseChain.size)
        assertEquals(2, baseChain.arcs.size)
        baseChain.isClosed = true
        val areaPriorToArcRemoval = baseChain.area
        baseChain.forgetArcs()
        assertTrue(baseChain.areArcsInPlace())
        assertEquals(11, baseChain.size)
        assertEquals(0, baseChain.arcs.size)
        assertEquals(areaPriorToArcRemoval, baseChain.area)
    }

    @Test
    fun setClosedDuplicatePoint() {
        val chain = Polyline()
        chain.add(Arc(Point(-859598, 2559876), Point(-1632771, 1022403), Point(-3170244, 249230)), Arc.FINE_ERROR)
        chain.add(Arc(Point(-3170244, -1657832), Point(-292804, -317564), Point(1047464, 2559876)), Arc.FINE_ERROR)
        chain.add(Point(-859598, 2559876))
        assertTrue(chain.areArcsInPlace())
        assertEquals(31, chain.size)
        chain.isClosed = true
        assertEquals(30, chain.size)
        assertTrue(chain.areArcsInPlace())
        assertTrue(circle2Arcs.areArcsInPlace())
        assertTrue(circle2Arcs.isClosed)
        assertEquals(16, circle2Arcs.size)
        assertTrue(circle2Arcs.isArcSegment(15))
        assertEquals(2, circle2Arcs.shapeCount)
        circle2Arcs.isClosed = false
        assertTrue(circle2Arcs.areArcsInPlace())
        assertFalse(circle2Arcs.isClosed)
        assertEquals(17, circle2Arcs.size)
        assertTrue(circle2Arcs.isArcSegment(15))
        assertFalse(circle2Arcs.isArcSegment(16))
    }

    @Test
    fun toggleClosed() {
        for (c in closeToggleShapeCases) {
            val slcCase = c.chain.copy()
            assertTrue(slcCase.areArcsInPlace())
            assertEquals(c.closed, slcCase.isClosed)
            assertEquals(c.before.shapes, slcCase.shapeCount)
            assertEquals(c.before.others, slcCase.size)
            slcCase.isClosed = !c.closed
            assertTrue(slcCase.areArcsInPlace())
            assertEquals(!c.closed, slcCase.isClosed)
            assertEquals(c.after.shapes, slcCase.shapeCount)
            assertEquals(c.after.others, slcCase.size)
            slcCase.isClosed = c.closed
            assertTrue(slcCase.areArcsInPlace())
            assertEquals(c.closed, slcCase.isClosed)
            assertEquals(c.before.shapes, slcCase.shapeCount)
            assertEquals(c.before.others, slcCase.size)
        }
    }

    @Test
    fun pointInPolygon() {
        val outline1 = polylineOf(outline1Points)
        val outline2 = polylineOf(outline2Points)
        val point1 = Point(1317757, 909133)
        val point2 = Point(1292633, 914942)
        outline1.isClosed = true
        outline2.isClosed = true
        assertTrue(outline1.contains(point1, 0))
        assertTrue(outline2.contains(point2, 0))
    }

    @Test
    fun removeShape() {
        for (c in removeShapeCases) {
            val slcCase = c.chain.copy()
            assertEquals(c.before.shapes, slcCase.shapeCount)
            assertEquals(c.before.others, slcCase.arcs.size)
            assertTrue(slcCase.areArcsInPlace())
            slcCase.removeShape(if (c.removeIndex < 0) slcCase.lastIndex else c.removeIndex)
            assertEquals(c.after.shapes, slcCase.shapeCount)
            assertEquals(c.after.others, slcCase.arcs.size)
            assertTrue(slcCase.areArcsInPlace())
        }
    }

    @Test
    fun removeShapeAfterSimplify() {
        for (c in removeShapeCases) {
            val slcCase = c.chain.copy()
            assertTrue(slcCase.areArcsInPlace())
            assertEquals(c.before.shapes, slcCase.shapeCount)
            assertEquals(c.before.others, slcCase.arcs.size)
            slcCase.simplify()
            assertTrue(slcCase.areArcsInPlace())
            assertEquals(c.before.shapes, slcCase.shapeCount)
            assertEquals(c.before.others, slcCase.arcs.size)
            slcCase.removeShape(if (c.removeIndex < 0) slcCase.lastIndex else c.removeIndex)
            assertTrue(slcCase.areArcsInPlace())
            assertEquals(c.after.shapes, slcCase.shapeCount)
            assertEquals(c.after.others, slcCase.arcs.size)
        }
    }

    @Test
    fun shapeCount() {
        assertEquals(1, circle1Arc.shapeCount)
        assertEquals(2, circle2Arcs.shapeCount)
        assertEquals(2, arcsCoincident.shapeCount)
        assertEquals(3, arcsCoincidentClosed.shapeCount)
        assertEquals(4, duplicateArcs.shapeCount)
        assertEquals(2, arcAndPoint.shapeCount)
        assertEquals(4, arcsAndSegMixed.shapeCount)
        assertEquals(2, segAndArcCoincident.shapeCount)
        assertEquals(0, emptyChain.shapeCount)
        assertEquals(0, onePoint.shapeCount)
        assertEquals(1, twoPoints.shapeCount)
        assertEquals(2, threePoints.shapeCount)
    }

    @Test
    fun nextShape() {
        assertEquals(-1, circle1Arc.nextShape(0))
        assertEquals(8, circle2Arcs.nextShape(0))
        assertEquals(-1, circle2Arcs.nextShape(8))
        assertEquals(8, arcsCoincident.nextShape(0))
        assertEquals(-1, arcsCoincident.nextShape(8))
        assertEquals(8, arcsCoincidentClosed.nextShape(0))
        assertEquals(13, arcsCoincidentClosed.nextShape(8))
        assertEquals(-1, arcsCoincidentClosed.nextShape(13))
        assertEquals(8, arcsIndependent.nextShape(0))
        assertEquals(9, arcsIndependent.nextShape(8))
        assertEquals(-1, arcsIndependent.nextShape(9))
        assertEquals(8, duplicateArcs.nextShape(0))
        assertEquals(13, duplicateArcs.nextShape(8))
        assertEquals(14, duplicateArcs.nextShape(13))
        assertEquals(-1, duplicateArcs.nextShape(14))
        assertEquals(8, arcAndPoint.nextShape(0))
        assertEquals(-1, arcAndPoint.nextShape(8))
        assertEquals(8, arcsAndSegMixed.nextShape(0))
        assertEquals(9, arcsAndSegMixed.nextShape(8))
        assertEquals(10, arcsAndSegMixed.nextShape(9))
        assertEquals(-1, arcsAndSegMixed.nextShape(10))
        assertEquals(-1, arcsAndSegMixed.nextShape(20))
        assertEquals(1, segAndArcCoincident.nextShape(0))
        assertEquals(-1, segAndArcCoincident.nextShape(1))
        assertEquals(-1, emptyChain.nextShape(0))
        assertEquals(-1, emptyChain.nextShape(1))
        assertEquals(-1, emptyChain.nextShape(2))
        assertEquals(-1, onePoint.nextShape(0))
        assertEquals(-1, onePoint.nextShape(1))
        assertEquals(-1, onePoint.nextShape(2))
        assertEquals(-1, twoPoints.nextShape(0))
        assertEquals(-1, twoPoints.nextShape(1))
        assertEquals(1, threePoints.nextShape(0))
        assertEquals(-1, threePoints.nextShape(1))
        assertEquals(-1, threePoints.nextShape(2))
    }

    @Test
    fun appendArc() {
        appendNearlyStraightArc()
        appendFullCircle()
        appendTinyCircle()
        appendShortArc()
        appendPointArc()
        appendShortStraightArc()
        appendFlatArc()
    }

    @Test
    fun arcWrappingToStartSharedPoints() {
        val arc1 = Arc(Point(100000, 0), Point(0, 100000), Point(-100000, 0))
        val arc2 = Arc(Point(-100000, 0), Point(0, -100000), Point(100000, 0))
        val chain = Polyline()
        chain.add(arc1, Arc.FINE_ERROR)
        chain.add(arc2, Arc.FINE_ERROR)
        assertEquals(13, chain.size)
        assertFalse(chain.isSharedPoint(0))
        assertFalse(chain.isArcEnd(0))
        assertTrue(chain.isArcStart(0))
        assertTrue(chain.isSharedPoint(6))
        assertTrue(chain.isArcEnd(6))
        assertTrue(chain.isArcStart(6))
        var endIndex = chain.size - 1
        assertFalse(chain.isSharedPoint(endIndex))
        assertTrue(chain.isArcEnd(endIndex))
        assertFalse(chain.isArcStart(endIndex))
        for (i in 0 until chain.size) {
            assertTrue(chain.isOnArc(i))
        }
        chain.isClosed = true
        assertEquals(12, chain.size)
        assertTrue(chain.isSharedPoint(0))
        assertTrue(chain.isArcEnd(0))
        assertTrue(chain.isArcStart(0))
        assertTrue(chain.isSharedPoint(6))
        assertTrue(chain.isArcEnd(6))
        assertTrue(chain.isArcStart(6))
        endIndex = chain.size - 1
        assertFalse(chain.isSharedPoint(endIndex))
        assertFalse(chain.isArcEnd(endIndex))
        assertFalse(chain.isArcStart(endIndex))
    }

    @Test
    fun split() {
        val seg1 = Segment(Point(0, 100000), Point(50000, 0))
        val seg2 = Segment(Point(200000, 0), Point(300000, 0))
        val arc = Arc.about(Point(200000, 0), Point(300000, 0), Angle.HALF)
        val chain = polyline(listOf(seg1.a, seg1.b))
        assertEquals(2, chain.size)
        chain.add(arc, Arc.FINE_ERROR)
        assertEquals(9, chain.size)
        chain.add(seg2.a)
        chain.add(seg2.b)
        assertEquals(11, chain.size)
        assertTrue(chain.areArcsInPlace())
        run {
            var chainCopy = chain.copy()
            assertEquals(-1, chainCopy.splitAt(Point(400000, 0)))
            assertEquals(chain.size, chainCopy.size)
            assertEquals(chain.arcs.size, chainCopy.arcs.size)
        }
        run {
            var chainCopy = chain.copy()
            var splitPoint = seg1.a + Point(5, -10)
            assertEquals(1, chainCopy.splitAt(splitPoint))
            assertTrue(chainCopy.areArcsInPlace())
            assertEquals(splitPoint, chainCopy[1])
            assertEquals(chain.size + 1, chainCopy.size)
            assertEquals(chain.arcs.size, chainCopy.arcs.size)
        }
        run {
            var chainCopy = chain.copy()
            var splitPoint = seg1.b
            assertEquals(1, chainCopy.splitAt(splitPoint))
            assertTrue(chainCopy.areArcsInPlace())
            assertEquals(splitPoint, chainCopy[1])
            assertEquals(chain.size, chainCopy.size)
            assertEquals(chain.arcs.size, chainCopy.arcs.size)
        }
        run {
            var chainCopy = chain.copy()
            var splitPoint = arc.start
            assertEquals(2, chainCopy.splitAt(splitPoint))
            assertTrue(chainCopy.areArcsInPlace())
            assertEquals(splitPoint, chainCopy[2])
            assertEquals(chain.size, chainCopy.size)
            assertEquals(chain.arcs.size, chainCopy.arcs.size)
        }
        run {
            var chainCopy = chain.copy()
            var splitPoint = arc.start + Point(-10, 130)
            assertEquals(3, chainCopy.splitAt(splitPoint))
            assertTrue(chainCopy.areArcsInPlace())
            assertEquals(splitPoint, chainCopy[3])
            assertTrue(chainCopy.isSharedPoint(3))
            assertEquals(chain.size + 1, chainCopy.size)
            assertEquals(chain.arcs.size + 1, chainCopy.arcs.size)
        }
    }

    @Test
    fun nearestPointPt() {
        val seg1 = Segment(Point(0, 100000), Point(50000, 0))
        val seg2 = Segment(Point(200000, 0), Point(300000, 0))
        val arc = Arc.about(Point(200000, 0), Point(300000, 0), Angle.HALF)
        val chain = polyline(listOf(seg1.a, seg1.b))
        assertEquals(2, chain.size)
        chain.add(arc, Arc.FINE_ERROR)
        assertEquals(9, chain.size)
        chain.add(seg2.a)
        chain.add(seg2.b)
        assertEquals(11, chain.size)
        assertTrue(chain.areArcsInPlace())
        val ptOnArcCloseToStart = Point(297553, 31697)
        val ptOnArcCloseToEnd = Point(139709, 82983)
        assertEquals(ptOnArcCloseToStart, chain.nearestPoint(ptOnArcCloseToStart, true))
        assertEquals(arc.start, chain.nearestPoint(ptOnArcCloseToStart, false))
        assertEquals(ptOnArcCloseToEnd, chain.nearestPoint(ptOnArcCloseToEnd, true))
        assertEquals(arc.end, chain.nearestPoint(ptOnArcCloseToEnd, false))
    }

    @Test
    fun replaceChain() {
        val linePts = mutableListOf(
            Point(206000000, 140110000),
            Point(192325020, 140110000),
            Point(192325020, 113348216),
            Point(192251784, 113274980),
            Point(175548216, 113274980),
            Point(175474980, 113348216),
            Point(175474980, 136694980),
            Point(160774511, 121994511),
            Point(160774511, 121693501),
            Point(160086499, 121005489),
            Point(159785489, 121005489),
            Point(159594511, 120814511),
            Point(160086499, 120814511),
            Point(160774511, 120126499),
            Point(160774511, 119153501),
            Point(160086499, 118465489),
            Point(159113501, 118465489),
            Point(158425489, 119153501),
            Point(158425489, 119645489),
            Point(157325020, 118545020),
            Point(157325020, 101925020),
            Point(208674980, 101925020),
            Point(208674980, 145474980),
            Point(192325020, 145474980),
            Point(192325020, 140110000),
        )
        val baseChain = polyline(linePts)
        assertEquals(linePts.size, baseChain.size)
        val replaceChain = polyline(listOf(Point(192325020, 140110000)))
        assertEquals(1, replaceChain.size)
        baseChain.replace(1, 23, replaceChain)
        assertEquals(linePts.size - (23 - 1), baseChain.size)
        baseChain.replace(baseChain.size - 1, baseChain.size - 1, Point(-1, -1))
        assertEquals(Point(-1, -1), baseChain.last())
    }

    @Test
    fun compareGeometry() {
        val chain1 = Polyline()
        chain1.add(0, 0)
        chain1.add(100, 0)
        chain1.add(100, 100)
        chain1.add(0, 100)
        chain1.isClosed = true
        val chain2 = chain1.copy()
        assertTrue(chain1.looksLike(chain2))
        chain2.setPoint(2, Point(101, 101))
        assertFalse(chain1.looksLike(chain2))
        assertTrue(chain1.looksLike(chain2, false, 2))
        val chain3 = Polyline()
        chain3.add(100, 0)
        chain3.add(100, 100)
        chain3.add(0, 100)
        chain3.add(0, 0)
        chain3.isClosed = true
        assertFalse(chain1.looksLike(chain3, false))
        assertTrue(chain1.looksLike(chain3, true))
        chain3.add(50, 50)
        assertFalse(chain1.looksLike(chain3, true))
        val chain4 = Polyline()
        chain4.add(0, 0)
        chain4.add(50, 0)
        chain4.add(100, 0)
        chain4.add(100, 100)
        chain4.add(0, 100)
        chain4.isClosed = true
        assertTrue(chain1.looksLike(chain4))
    }

    @Test
    fun compareGeometryReversed() {
        val ptsA = mutableListOf(Point(0, 0), Point(100, 0), Point(100, 100), Point(0, 100))
        val ptsB = mutableListOf(Point(0, 0), Point(0, 100), Point(100, 100), Point(100, 0))
        val chainA = polyline(ptsA, closed = true)
        val chainB = polyline(ptsB, closed = true)
        assertFalse(chainA.looksLike(chainB, false))
        assertTrue(chainA.looksLike(chainB, true))
    }

    @Test
    fun collideSegSinglePointChain() {
        val chain = Polyline()
        chain.add(Point(23025000, 9475000))
        val seg = Segment(Point(24800000, 4650000), Point(28520000, 8370000))
        assertFalse(chain.collides(seg, 1179499))
    }
}

/** How many shapes a line has, and how many points or arcs. */
private class Counts(val shapes: Int, val others: Int)

private class CloseToggleShapeCase(val ctxName: String, val chain: Polyline, val closed: Boolean, val before: Counts, val after: Counts)

private val closeToggleShapeCases = mutableListOf(
    CloseToggleShapeCase("Circle1Arc", SlcCases().circle1Arc, true, Counts(1, 15), Counts(1, 16)),
    CloseToggleShapeCase("Circle2Arcs", SlcCases().circle2Arcs, true, Counts(2, 16), Counts(2, 17)),
    CloseToggleShapeCase("ArcsCoincident", SlcCases().arcsCoincident, false, Counts(2, 14), Counts(3, 14)),
    CloseToggleShapeCase("ArcsCoincidentClosed", SlcCases().arcsCoincidentClosed, true, Counts(3, 14), Counts(2, 14)),
    CloseToggleShapeCase("ArcsIndependent", SlcCases().arcsIndependent, false, Counts(3, 18), Counts(4, 18)),
    CloseToggleShapeCase("DuplicateArcs", SlcCases().duplicateArcs, false, Counts(4, 20), Counts(5, 20)),
    CloseToggleShapeCase("ArcAndPoint", SlcCases().arcAndPoint, false, Counts(2, 10), Counts(3, 10)),
    CloseToggleShapeCase("ArcsAndSegMixed", SlcCases().arcsAndSegMixed, false, Counts(4, 19), Counts(5, 19)),
    CloseToggleShapeCase("OnePoint", SlcCases().onePoint, false, Counts(0, 1), Counts(0, 1)),
    CloseToggleShapeCase("TwoPoints", SlcCases().twoPoints, false, Counts(1, 2), Counts(2, 2)),
    CloseToggleShapeCase("ThreePoints", SlcCases().threePoints, false, Counts(2, 3), Counts(3, 3)),
)

private class RemoveShapeCase(val ctxName: String, val chain: Polyline, val before: Counts, val removeIndex: Int, val after: Counts)

private val removeShapeCases = mutableListOf(
    RemoveShapeCase("Circle1Arc - 1st arc - index on start", SlcCases().circle1Arc, Counts(1, 1), 0, Counts(0, 0)),
    RemoveShapeCase("Circle1Arc - 1st arc - index on mid", SlcCases().circle1Arc, Counts(1, 1), 8, Counts(0, 0)),
    RemoveShapeCase("Circle1Arc - 1st arc - index on end", SlcCases().circle1Arc, Counts(1, 1), 14, Counts(0, 0)),
    RemoveShapeCase("Circle1Arc - 1st arc - index on  -1", SlcCases().circle1Arc, Counts(1, 1), -1, Counts(0, 0)),
    RemoveShapeCase("Circle1Arc - invalid index", SlcCases().circle1Arc, Counts(1, 1), 15, Counts(1, 1)),
    RemoveShapeCase("Circle2Arcs - 1st arc - index on start", SlcCases().circle2Arcs, Counts(2, 2), 0, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - 1st arc - index on mid", SlcCases().circle2Arcs, Counts(2, 2), 3, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - 1st arc - index on end", SlcCases().circle2Arcs, Counts(2, 2), 7, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on start", SlcCases().circle2Arcs, Counts(2, 2), 8, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on mid", SlcCases().circle2Arcs, Counts(2, 2), 11, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on end", SlcCases().circle2Arcs, Counts(2, 2), 15, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on  -1", SlcCases().circle2Arcs, Counts(2, 2), -1, Counts(2, 1)),
    RemoveShapeCase("Circle2Arcs - invalid index", SlcCases().circle2Arcs, Counts(2, 2), 16, Counts(2, 2)),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on start", SlcCases().arcsCoincident, Counts(2, 2), 0, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on mid", SlcCases().arcsCoincident, Counts(2, 2), 3, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on end", SlcCases().arcsCoincident, Counts(2, 2), 7, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on start", SlcCases().arcsCoincident, Counts(2, 2), 8, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on mid", SlcCases().arcsCoincident, Counts(2, 2), 10, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on end", SlcCases().arcsCoincident, Counts(2, 2), 13, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on  -1", SlcCases().arcsCoincident, Counts(2, 2), -1, Counts(1, 1)),
    RemoveShapeCase("ArcsCoinc. - invalid idx", SlcCases().arcsCoincident, Counts(2, 2), 14, Counts(2, 2)),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on start", SlcCases().arcsCoincident, Counts(2, 2), 0, Counts(1, 1)),
    RemoveShapeCase("A.Co.Closed - 1st arc - idx on start", SlcCases().arcsCoincidentClosed, Counts(3, 2), 1, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - 1st arc - idx on mid", SlcCases().arcsCoincidentClosed, Counts(3, 2), 3, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - 1st arc - idx on end", SlcCases().arcsCoincidentClosed, Counts(3, 2), 7, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on start", SlcCases().arcsCoincidentClosed, Counts(3, 2), 8, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on mid", SlcCases().arcsCoincidentClosed, Counts(3, 2), 10, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on end", SlcCases().arcsCoincidentClosed, Counts(3, 2), 13, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on  -1", SlcCases().arcsCoincidentClosed, Counts(3, 2), -1, Counts(2, 1)),
    RemoveShapeCase("A.Co.Closed - invalid idx", SlcCases().arcsCoincidentClosed, Counts(3, 2), 14, Counts(3, 2)),
    RemoveShapeCase("ArcsIndep. - 1st arc - idx on start", SlcCases().arcsIndependent, Counts(3, 2), 0, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - 1st arc - idx on mid", SlcCases().arcsIndependent, Counts(3, 2), 3, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - 1st arc - idx on end", SlcCases().arcsIndependent, Counts(3, 2), 8, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on start", SlcCases().arcsIndependent, Counts(3, 2), 9, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on mid", SlcCases().arcsIndependent, Counts(3, 2), 12, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on end", SlcCases().arcsIndependent, Counts(3, 2), 17, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on  -1", SlcCases().arcsIndependent, Counts(3, 2), -1, Counts(1, 1)),
    RemoveShapeCase("ArcsIndep. - invalid idx", SlcCases().arcsIndependent, Counts(3, 2), 18, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 1st arc - idx on start", SlcCases().duplicateArcs, Counts(4, 3), 0, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 1st arc - idx on mid", SlcCases().duplicateArcs, Counts(4, 3), 3, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 1st arc - idx on end", SlcCases().duplicateArcs, Counts(4, 3), 7, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 2nd arc - idx on start", SlcCases().duplicateArcs, Counts(4, 3), 8, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 2nd arc - idx on mid", SlcCases().duplicateArcs, Counts(4, 3), 10, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 2nd arc - idx on end", SlcCases().duplicateArcs, Counts(4, 3), 13, Counts(3, 2)),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on start", SlcCases().duplicateArcs, Counts(4, 3), 14, Counts(2, 2)),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on mid", SlcCases().duplicateArcs, Counts(4, 3), 17, Counts(2, 2)),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on end", SlcCases().duplicateArcs, Counts(4, 3), 19, Counts(2, 2)),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on  -1", SlcCases().duplicateArcs, Counts(4, 3), -1, Counts(2, 2)),
    RemoveShapeCase("Dup.Arcs - invalid idx", SlcCases().duplicateArcs, Counts(4, 3), 20, Counts(4, 3)),
    RemoveShapeCase("Arcs Mixed - 1st arc - idx on start", SlcCases().arcsAndSegMixed, Counts(4, 2), 0, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - 1st arc - idx on mid", SlcCases().arcsAndSegMixed, Counts(4, 2), 3, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - 1st arc - idx on end", SlcCases().arcsAndSegMixed, Counts(4, 2), 8, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - Straight segment", SlcCases().arcsAndSegMixed, Counts(4, 2), 9, Counts(3, 2)),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on start", SlcCases().arcsAndSegMixed, Counts(4, 2), 10, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on mid", SlcCases().arcsAndSegMixed, Counts(4, 2), 14, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on end", SlcCases().arcsAndSegMixed, Counts(4, 2), 18, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on  -1", SlcCases().arcsAndSegMixed, Counts(4, 2), -1, Counts(2, 1)),
    RemoveShapeCase("Arcs Mixed - invalid idx", SlcCases().arcsAndSegMixed, Counts(4, 2), 19, Counts(4, 2)),
)

private fun appendNearlyStraightArc() {
    val arc = Arc(Point(100000, 0), Point(0, 2499), Point(-100000, 0))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(0, chain.arcs.size)
    assertEquals(2, chain.size)
    assertEquals(Point(100000, 0), chain[0])
    assertEquals(Point(-100000, 0), chain[1])
    assertEquals(Point(-100000, 0), chain.last())
}

private fun appendFullCircle() {
    val arc = Arc(Point(100000, 0), Point(0, 0), Point(100000, 0))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(1, chain.arcs.size)
    assertEquals(10, chain.size)
    assertEquals(Point(100000, 0), chain[0])
    assertEquals(Point(100000, 0), chain[9])
    assertEquals(Point(100000, 0), chain.last())
}

private fun appendTinyCircle() {
    val arc = Arc(Point(2499, 0), Point(0, 0), Point(2499, 0))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(0, chain.arcs.size)
    assertEquals(1, chain.size)
    assertEquals(Point(2499, 0), chain[0])
}

private fun appendShortArc() {
    val arc = Arc(Point(1767, 0), Point(2499, 2499), Point(0, 1767))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(0, chain.arcs.size)
    assertEquals(2, chain.size)
    assertEquals(Point(1767, 0), chain[0])
    assertEquals(Point(0, 1767), chain[1])
}

private fun appendPointArc() {
    val arc = Arc(Point(2499, 0), Point(2499, 0), Point(2499, 0))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(0, chain.arcs.size)
    assertEquals(1, chain.size)
    assertEquals(Point(2499, 0), chain[0])
}

private fun appendShortStraightArc() {
    val arc = Arc(Point(2499, 0), Point(2500, 0), Point(2501, 0))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(0, chain.arcs.size)
    assertEquals(2, chain.size)
    assertEquals(Point(2499, 0), chain[0])
    assertEquals(Point(2501, 0), chain[1])
}

private fun appendFlatArc() {
    val arc = Arc(Point(-100000, 0), Point(0, 1), Point(100000, 0))
    val chain = Polyline()
    chain.add(arc, Arc.FINE_ERROR)
    assertTrue(chain.areArcsInPlace())
    assertEquals(0, chain.arcs.size)
    assertEquals(2, chain.size)
    assertEquals(Point(-100000, 0), chain[0])
    assertEquals(Point(100000, 0), chain[1])
}

private val outline1Points = intArrayOf(
    1316455, 913576, 1316455, 901129, 1321102, 901129, 1322152, 901191, 1323055, 901365, 1323830, 901639, 1324543, 902036,
    1325121, 902521, 1325581, 903100, 1325914, 903759, 1326120, 904516, 1326193, 905390, 1326121, 906253, 1325915, 907005,
    1325581, 907667, 1325121, 908248, 1324543, 908735, 1323830, 909132, 1323055, 909406, 1322153, 909579, 1321102, 909641,
    1317174, 909641, 1317757, 909027, 1317757, 913576,
)

private val outline2Points = intArrayOf(
    1297076, 916244, 1284629, 916244, 1284629, 911597, 1284691, 910547, 1284865, 909644, 1285139, 908869, 1285536, 908156,
    1286021, 907578, 1286600, 907118, 1287259, 906785, 1288016, 906579, 1288890, 906506, 1289753, 906578, 1290505, 906784,
    1291167, 907118, 1291748, 907578, 1292235, 908156, 1292632, 908869, 1292906, 909644, 1293079, 910546, 1293141, 911597,
    1293141, 915525, 1292527, 914942, 1297076, 914942,
)
