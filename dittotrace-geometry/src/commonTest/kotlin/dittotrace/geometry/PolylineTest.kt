package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
            run {
                val slcCase = c.chain.copy()
                assertTrue(slcCase.areArcsInPlace())
                assertEquals(c.closed, slcCase.isClosed)
                assertEquals(c.shapeCount, slcCase.shapeCount)
                assertEquals(c.pointCount, slcCase.size)
                slcCase.isClosed = !c.closed
                assertTrue(slcCase.areArcsInPlace())
                assertEquals(!c.closed, slcCase.isClosed)
                assertEquals(c.expectedShapeCount, slcCase.shapeCount)
                assertEquals(c.expectedPointCount, slcCase.size)
                slcCase.isClosed = c.closed
                assertTrue(slcCase.areArcsInPlace())
                assertEquals(c.closed, slcCase.isClosed)
                assertEquals(c.shapeCount, slcCase.shapeCount)
                assertEquals(c.pointCount, slcCase.size)
            }
        }
    }

    @Test
    fun pointInPolygon() {
        val outline1 =
            polyline(
                listOf(
                    Point(
                        1316455,
                        913576,
                    ),
                    Point(
                        1316455,
                        901129,
                    ),
                    Point(
                        1321102,
                        901129,
                    ),
                    Point(
                        1322152,
                        901191,
                    ),
                    Point(
                        1323055,
                        901365,
                    ),
                    Point(
                        1323830,
                        901639,
                    ),
                    Point(
                        1324543,
                        902036,
                    ),
                    Point(
                        1325121,
                        902521,
                    ),
                    Point(
                        1325581,
                        903100,
                    ),
                    Point(
                        1325914,
                        903759,
                    ),
                    Point(
                        1326120,
                        904516,
                    ),
                    Point(
                        1326193,
                        905390,
                    ),
                    Point(
                        1326121,
                        906253,
                    ),
                    Point(
                        1325915,
                        907005,
                    ),
                    Point(
                        1325581,
                        907667,
                    ),
                    Point(
                        1325121,
                        908248,
                    ),
                    Point(
                        1324543,
                        908735,
                    ),
                    Point(
                        1323830,
                        909132,
                    ),
                    Point(
                        1323055,
                        909406,
                    ),
                    Point(1322153, 909579), Point(1321102, 909641), Point(1317174, 909641), Point(1317757, 909027), Point(1317757, 913576),
                ),
            )
        val outline2 =
            polyline(
                listOf(
                    Point(
                        1297076,
                        916244,
                    ),
                    Point(
                        1284629,
                        916244,
                    ),
                    Point(
                        1284629,
                        911597,
                    ),
                    Point(
                        1284691,
                        910547,
                    ),
                    Point(
                        1284865,
                        909644,
                    ),
                    Point(
                        1285139,
                        908869,
                    ),
                    Point(
                        1285536,
                        908156,
                    ),
                    Point(
                        1286021,
                        907578,
                    ),
                    Point(
                        1286600,
                        907118,
                    ),
                    Point(
                        1287259,
                        906785,
                    ),
                    Point(
                        1288016,
                        906579,
                    ),
                    Point(
                        1288890,
                        906506,
                    ),
                    Point(
                        1289753,
                        906578,
                    ),
                    Point(
                        1290505,
                        906784,
                    ),
                    Point(
                        1291167,
                        907118,
                    ),
                    Point(
                        1291748,
                        907578,
                    ),
                    Point(
                        1292235,
                        908156,
                    ),
                    Point(
                        1292632,
                        908869,
                    ),
                    Point(
                        1292906,
                        909644,
                    ),
                    Point(1293079, 910546), Point(1293141, 911597), Point(1293141, 915525), Point(1292527, 914942), Point(1297076, 914942),
                ),
            )
        val point1 = Point(1317757, 909133)
        val point2 = Point(1292633, 914942)
        outline1.isClosed = true
        outline2.isClosed = true
        assertTrue(outline1.contains(point1, 0))
        assertTrue(outline2.contains(point2, 0))
    }

    @Test
    fun simplifyDuplicatePoint() {
        val chain = Polyline()
        chain.add(Point(100, 100))
        chain.add(Point(100, 100), true)
        chain.add(Point(200, 100))
        assertTrue(chain.areArcsInPlace())
        assertEquals(3, chain.size)
        chain.simplify()
        assertEquals(2, chain.size)
        assertTrue(chain.areArcsInPlace())
    }

    @Test
    fun simplifyKeepEndPoint() {
        val chain = Polyline()
        chain.add(Point(114772424, 90949410))
        chain.add(Point(114767360, 90947240))
        chain.add(Point(114772429, 90947228))
        chain.isClosed = true
        assertTrue(chain.areArcsInPlace())
        assertEquals(3, chain.size)
        chain.simplify()
        assertEquals(3, chain.size)
        assertTrue(chain.areArcsInPlace())
    }

    @Test
    fun simplifyPNSChain() {
        val chain = Polyline()
        chain.add(Point(157527820, 223074385))
        chain.add(Point(186541122, 159990156))
        chain.add(Point(186528624, 159977658))
        chain.add(Point(186528624, 159770550))
        chain.add(Point(186528625, 159366691))
        chain.add(Point(186541122, 159354195))
        chain.add(Point(186541122, 155566877))
        chain.add(Point(187291125, 154816872))
        chain.add(Point(187291125, 147807837))
        chain.add(Point(189301788, 145797175))
        chain.add(Point(194451695, 145797175))
        chain.add(Point(195021410, 146366890))
        assertTrue(chain.areArcsInPlace())
        assertEquals(12, chain.size)
        chain.simplify(10)
        assertEquals(11, chain.size)
    }

    @Test
    fun simplifyComplexChain() {
        val chain = Polyline()
        chain.add(Point(130000, 147320))
        chain.add(Point(125730, 147320))
        chain.add(Point(125730, 150630))
        chain.add(Point(128800, 153700))
        chain.add(Point(150300, 153700))
        chain.add(Point(151500, 152500))
        chain.add(Point(151500, 148900))
        chain.add(Point(149920, 147320))
        chain.add(Point(140000, 147320))
        assertTrue(chain.areArcsInPlace())
        assertEquals(9, chain.size)
        chain.simplify()
        assertEquals(9, chain.size)
        chain.isClosed = true
        chain.simplify()
        assertEquals(8, chain.size)
    }

    @Test
    fun removeShape() {
        for (c in removeShapeCases) {
            run {
                val slcCase = c.chain.copy()
                assertEquals(c.shapeCount, slcCase.shapeCount)
                assertEquals(c.arcCount, slcCase.arcs.size)
                assertTrue(slcCase.areArcsInPlace())
                slcCase.removeShape(if (c.removeIndex < 0) slcCase.lastIndex else c.removeIndex)
                assertEquals(c.expectedShapeCount, slcCase.shapeCount)
                assertEquals(c.expectedArcCount, slcCase.arcs.size)
                assertTrue(slcCase.areArcsInPlace())
            }
        }
    }

    @Test
    fun removeShapeAfterSimplify() {
        for (c in removeShapeCases) {
            run {
                val slcCase = c.chain.copy()
                assertTrue(slcCase.areArcsInPlace())
                assertEquals(c.shapeCount, slcCase.shapeCount)
                assertEquals(c.arcCount, slcCase.arcs.size)
                slcCase.simplify()
                assertTrue(slcCase.areArcsInPlace())
                assertEquals(c.shapeCount, slcCase.shapeCount)
                assertEquals(c.arcCount, slcCase.arcs.size)
                slcCase.removeShape(if (c.removeIndex < 0) slcCase.lastIndex else c.removeIndex)
                assertTrue(slcCase.areArcsInPlace())
                assertEquals(c.expectedShapeCount, slcCase.shapeCount)
                assertEquals(c.expectedArcCount, slcCase.arcs.size)
            }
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
        run {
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
        run {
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
        run {
            val arc = Arc(Point(2499, 0), Point(0, 0), Point(2499, 0))
            val chain = Polyline()
            chain.add(arc, Arc.FINE_ERROR)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
            assertEquals(1, chain.size)
            assertEquals(Point(2499, 0), chain[0])
        }
        run {
            val arc = Arc(Point(1767, 0), Point(2499, 2499), Point(0, 1767))
            val chain = Polyline()
            chain.add(arc, Arc.FINE_ERROR)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
            assertEquals(2, chain.size)
            assertEquals(Point(1767, 0), chain[0])
            assertEquals(Point(0, 1767), chain[1])
        }
        run {
            val arc = Arc(Point(2499, 0), Point(2499, 0), Point(2499, 0))
            val chain = Polyline()
            chain.add(arc, Arc.FINE_ERROR)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
            assertEquals(1, chain.size)
            assertEquals(Point(2499, 0), chain[0])
        }
        run {
            val arc = Arc(Point(2499, 0), Point(2500, 0), Point(2501, 0))
            val chain = Polyline()
            chain.add(arc, Arc.FINE_ERROR)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
            assertEquals(2, chain.size)
            assertEquals(Point(2499, 0), chain[0])
            assertEquals(Point(2501, 0), chain[1])
        }
        run {
            val arc = Arc(Point(-100000, 0), Point(0, 1), Point(100000, 0))
            val chain = Polyline()
            chain.add(arc, Arc.FINE_ERROR)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
            assertEquals(2, chain.size)
            assertEquals(Point(-100000, 0), chain[0])
            assertEquals(Point(100000, 0), chain[1])
        }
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
    fun slice() {
        val targetSegment = Segment(Point(200000, 0), Point(300000, 0))
        val firstArc = Arc.about(Point(200000, 0), Point(300000, 0), Angle.HALF)
        val secondArc = Arc.about(Point(-200000, -200000), Point(-300000, -100000), -Angle.HALF)
        val tol = Arc.FINE_ERROR
        val chain = polyline(listOf(Point(0, 0), Point(0, 100000), Point(100000, 0)))
        assertEquals(3, chain.size)
        chain.add(firstArc, Arc.FINE_ERROR)
        assertEquals(10, chain.size)
        chain.add(targetSegment.a)
        chain.add(targetSegment.b)
        assertEquals(12, chain.size)
        chain.add(secondArc, Arc.FINE_ERROR)
        assertEquals(20, chain.size)
        assertTrue(chain.areArcsInPlace())
        run {
            var sliceResult = chain.slice(9, 18, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            val expectedSliceArc0 = Arc.ofCenter(secondArc.start, chain[18], secondArc.center, secondArc.isClockwise)
            assertEquals(expectedSliceArc0.start, sliceResult.arcs[0].start)
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, tol))
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.end, tol))
            assertEquals(10, sliceResult.size)
            assertEquals(firstArc.end, sliceResult[0])
            assertEquals(targetSegment.a, sliceResult[1])
            assertEquals(targetSegment.b, sliceResult[2])
            assertEquals(expectedSliceArc0.start, sliceResult[3])
            assertTrue(sliceResult.isArcStart(3))
            for (i in 4..8) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 3..7) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(9))
            assertEquals(expectedSliceArc0.end, sliceResult[9])
        }
        run {
            var sliceResult = chain.slice(5, 12, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            val expectedSliceArc0 = Arc.ofCenter(chain[5], firstArc.end, firstArc.center, firstArc.isClockwise)
            assertEquals(expectedSliceArc0.end, sliceResult.arcs[0].end)
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, tol))
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.start, tol))
            assertEquals(8, sliceResult.size)
            assertEquals(expectedSliceArc0.start, sliceResult[0])
            assertTrue(sliceResult.isArcStart(0))
            for (i in 1..4) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 0..3) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(4))
            assertEquals(expectedSliceArc0.end, sliceResult[4])
            assertEquals(targetSegment.a, sliceResult[5])
            assertEquals(targetSegment.b, sliceResult[6])
            assertEquals(secondArc.start, sliceResult[7])
        }
        run {
            var sliceResult = chain.slice(3, 9, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            var sliceArc0 = sliceResult.arcs[0]
            assertEquals(sliceArc0.end, firstArc.end)
            assertEquals(sliceArc0.mid, firstArc.mid)
            assertEquals(sliceArc0.end, firstArc.end)
            assertEquals(7, sliceResult.size)
            assertEquals(sliceArc0.start, sliceResult[0])
            assertTrue(sliceResult.isArcStart(0))
            for (i in 1..6) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 0..5) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(6))
            assertEquals(sliceArc0.end, sliceResult[6])
        }
        run {
            var sliceResult = chain.slice(3, 12, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            var sliceArc0 = sliceResult.arcs[0]
            assertEquals(sliceArc0.end, firstArc.end)
            assertEquals(sliceArc0.mid, firstArc.mid)
            assertEquals(sliceArc0.end, firstArc.end)
            assertEquals(10, sliceResult.size)
            assertEquals(sliceArc0.start, sliceResult[0])
            assertTrue(sliceResult.isArcStart(0))
            for (i in 1..6) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 0..5) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(6))
            assertEquals(sliceArc0.end, sliceResult[6])
            assertEquals(targetSegment.a, sliceResult[7])
            assertEquals(targetSegment.b, sliceResult[8])
            assertEquals(secondArc.start, sliceResult[9])
        }
        run {
            var chainCopy = chain.copy()
            chainCopy.add(Point(400000, 400000))
            var sliceResult = chainCopy.slice(11, chainCopy.lastIndex, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(Point(400000, 400000), sliceResult.last())
        }
        run {
            var chainCopy = SlcCases().onePoint
            var sliceResult = chainCopy.slice(0, chainCopy.lastIndex, Arc.FINE_ERROR)
            assertEquals(1, sliceResult.size)
            assertEquals(Point(233450000, 228360000), sliceResult[0])
            assertEquals(Point(233450000, 228360000), sliceResult.last())
        }
        run {
            var chainCopy = SlcCases().twoPoints
            var sliceResult = chainCopy.slice(0, chainCopy.lastIndex, Arc.FINE_ERROR)
            assertEquals(2, sliceResult.size)
            assertEquals(Point(233450000, 228360000), sliceResult[0])
            assertEquals(Point(263450000, 258360000), sliceResult[1])
            assertEquals(Point(263450000, 258360000), sliceResult.last())
        }
        run {
            var sliceResult = chain.slice(12, 19, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            var sliceArc0 = sliceResult.arcs[0]
            assertEquals(sliceArc0.end, secondArc.end)
            assertEquals(sliceArc0.mid, secondArc.mid)
            assertEquals(sliceArc0.end, secondArc.end)
            assertEquals(8, sliceResult.size)
            assertEquals(sliceArc0.start, sliceResult[0])
            assertTrue(sliceResult.isArcStart(0))
            for (i in 1..7) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 0..6) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(7))
            assertEquals(sliceArc0.end, sliceResult[7])
        }
        run {
            var sliceResult = chain.slice(16, 19, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            val expectedSliceArc0 = Arc.ofCenter(chain[16], secondArc.end, secondArc.center, secondArc.isClockwise)
            assertEquals(expectedSliceArc0.end, sliceResult.arcs[0].end)
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, tol))
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.start, tol))
            assertEquals(4, sliceResult.size)
            assertEquals(expectedSliceArc0.start, sliceResult[0])
            assertTrue(sliceResult.isArcStart(0))
            for (i in 1..3) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 0..2) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(3))
            assertEquals(expectedSliceArc0.end, sliceResult[3])
        }
        run {
            val chain10 = Polyline()
            chain10.add(firstArc, Arc.FINE_ERROR)
            var sliceResult = chain10.slice(3, 6, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            val expectedSliceArc0 = Arc.ofCenter(chain10[3], firstArc.end, firstArc.center, firstArc.isClockwise)
            assertEquals(expectedSliceArc0.end, sliceResult.arcs[0].end)
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, tol))
            assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.start, tol))
            assertEquals(4, sliceResult.size)
            assertEquals(expectedSliceArc0.start, sliceResult[0])
            assertTrue(sliceResult.isArcStart(0))
            for (i in 1..3) {
                assertFalse(sliceResult.isArcStart(i))
            }
            for (i in 0..2) {
                assertFalse(sliceResult.isArcEnd(i))
            }
            assertTrue(sliceResult.isArcEnd(3))
            assertEquals(expectedSliceArc0.end, sliceResult[3])
        }
        run {
            var sliceResult = chain.slice(14, 16, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(1, sliceResult.arcs.size)
            assertEquals(3, sliceResult.size)
            assertEquals(chain[14], sliceResult.arcs[0].start)
            assertEquals(chain[16], sliceResult.arcs[0].end)
            assertTrue(sliceResult.arcs[0].collides(chain[15], tol))
            assertTrue(sliceResult.isArcStart(0))
            assertTrue(sliceResult.isArcEnd(2))
        }
        run {
            var sliceResult = chain.slice(15, 15, Arc.FINE_ERROR)
            assertTrue(sliceResult.areArcsInPlace())
            assertEquals(0, sliceResult.arcs.size)
            assertEquals(1, sliceResult.size)
            assertEquals(chain[15], sliceResult[0])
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
    fun simplifyWithToleranceIssue22597() {
        val chain = Polyline()
        chain.add(Point(135095398, 233618441))
        chain.add(Point(135024554, 233546880))
        chain.add(Point(134887999, 233398857))
        chain.add(Point(134757514, 233245455))
        chain.add(Point(134633313, 233086923))
        chain.add(Point(134515595, 232923519))
        chain.add(Point(134404553, 232755507))
        chain.add(Point(134300366, 232583161))
        chain.add(Point(134203203, 232406759))
        chain.add(Point(134113222, 232226587))
        chain.add(Point(134030567, 232042939))
        chain.add(Point(133955377, 231856111))
        chain.add(Point(133887768, 231666408))
        chain.add(Point(133827854, 231474135))
        chain.add(Point(133775731, 231279607))
        chain.add(Point(133731482, 231083137))
        chain.add(Point(133695180, 230885045))
        chain.add(Point(133666884, 230685652))
        chain.add(Point(133646639, 230485281))
        chain.add(Point(133634480, 230284257))
        chain.add(Point(133630425, 230082907))
        chain.add(Point(133634480, 229881557))
        chain.add(Point(133646639, 229680533))
        chain.add(Point(133666884, 229480162))
        chain.add(Point(133695180, 229280769))
        chain.add(Point(133731482, 229082677))
        chain.add(Point(133775731, 228886207))
        chain.add(Point(133827854, 228691679))
        chain.add(Point(133887768, 228499406))
        chain.add(Point(133955377, 228309703))
        chain.add(Point(134030567, 228122875))
        chain.add(Point(134113222, 227939227))
        chain.add(Point(134203203, 227759055))
        chain.add(Point(134300366, 227582653))
        chain.add(Point(134404553, 227410307))
        chain.add(Point(134515595, 227242295))
        chain.add(Point(134633313, 227078891))
        chain.add(Point(134757514, 226920359))
        chain.add(Point(134887999, 226766957))
        chain.add(Point(135024554, 226618934))
        chain.add(Point(135095398, 226547373))
        chain.add(Point(148530427, 213112344))
        chain.add(Point(148601988, 213041500))
        chain.add(Point(148750011, 212904945))
        chain.add(Point(148903413, 212774460))
        chain.add(Point(149061945, 212650259))
        chain.add(Point(149225349, 212532541))
        chain.add(Point(149393361, 212421499))
        chain.add(Point(149565707, 212317312))
        chain.add(Point(149742109, 212220149))
        chain.add(Point(149922281, 212130168))
        chain.add(Point(150105929, 212047514))
        chain.add(Point(150292757, 211972323))
        chain.add(Point(150482460, 211904715))
        chain.add(Point(150674733, 211844800))
        chain.add(Point(150869261, 211792677))
        chain.add(Point(151065731, 211748428))
        chain.add(Point(151263823, 211712126))
        chain.add(Point(151463216, 211683830))
        chain.add(Point(151710655, 211863478))
        chain.add(Point(151864611, 211651426))
        chain.add(Point(152065961, 211647371))
        chain.add(Point(152267311, 211651426))
        chain.add(Point(152468335, 211663586))
        chain.add(Point(152668706, 211683830))
        chain.add(Point(152868099, 211712126))
        chain.add(Point(153066191, 211748428))
        chain.add(Point(153262661, 211792677))
        chain.add(Point(153457189, 211844800))
        chain.add(Point(153649462, 211904715))
        chain.add(Point(153839165, 211972323))
        chain.add(Point(154025993, 212047514))
        chain.add(Point(154209641, 212130168))
        chain.add(Point(154389813, 212220149))
        chain.add(Point(154566215, 212317312))
        chain.add(Point(154738561, 212421499))
        chain.add(Point(154906573, 212532541))
        chain.add(Point(155069977, 212650259))
        chain.add(Point(155228509, 212774460))
        chain.add(Point(155381911, 212904945))
        chain.add(Point(155529934, 213041500))
        chain.add(Point(155601495, 213112344))
        chain.add(Point(160551242, 218062092))
        chain.add(Point(160622086, 218133653))
        chain.add(Point(160758641, 218281676))
        chain.add(Point(160889126, 218435078))
        chain.add(Point(161013327, 218593610))
        chain.add(Point(161131045, 218757014))
        chain.add(Point(161242087, 218925026))
        chain.add(Point(161346274, 219097372))
        chain.add(Point(161443437, 219273774))
        chain.add(Point(161533418, 219453946))
        chain.add(Point(161616072, 219637594))
        chain.add(Point(161691263, 219824422))
        chain.add(Point(161758871, 220014125))
        chain.add(Point(161818786, 220206398))
        chain.add(Point(161870909, 220400926))
        chain.add(Point(161915158, 220597396))
        chain.add(Point(161951460, 220795488))
        chain.add(Point(161979756, 220994881))
        chain.add(Point(162000000, 221195252))
        chain.add(Point(162012160, 221396276))
        chain.add(Point(162016215, 221597626))
        chain.add(Point(162012160, 221798976))
        chain.add(Point(162000000, 222000000))
        chain.add(Point(161979756, 222200371))
        chain.add(Point(161951460, 222399764))
        chain.add(Point(161915158, 222597856))
        chain.add(Point(161870909, 222794326))
        chain.add(Point(161818786, 222988854))
        chain.add(Point(161758871, 223181127))
        chain.add(Point(161691263, 223370830))
        chain.add(Point(161616072, 223557658))
        chain.add(Point(161533418, 223741306))
        chain.add(Point(161443437, 223921478))
        chain.add(Point(161346274, 224097880))
        chain.add(Point(161242087, 224270226))
        chain.add(Point(161131045, 224438238))
        chain.add(Point(161013327, 224601642))
        chain.add(Point(160889126, 224760174))
        chain.add(Point(160758641, 224913576))
        chain.add(Point(160622086, 225061599))
        chain.add(Point(160551242, 225133160))
        chain.add(Point(147116213, 238568188))
        chain.add(Point(147044657, 238639037))
        chain.add(Point(146896633, 238775592))
        chain.add(Point(146743231, 238906077))
        chain.add(Point(146584699, 239030279))
        chain.add(Point(146421295, 239147996))
        chain.add(Point(146253283, 239259039))
        chain.add(Point(146080936, 239363226))
        chain.add(Point(145904534, 239460389))
        chain.add(Point(145724362, 239550371))
        chain.add(Point(145540714, 239633024))
        chain.add(Point(145353886, 239708216))
        chain.add(Point(145164182, 239775824))
        chain.add(Point(144971909, 239835739))
        chain.add(Point(144777380, 239887863))
        chain.add(Point(144580910, 239932111))
        chain.add(Point(144382818, 239968413))
        chain.add(Point(144183424, 239996709))
        chain.add(Point(143983053, 240016953))
        chain.add(Point(143782029, 240029113))
        chain.add(Point(143580679, 240033169))
        chain.add(Point(143379329, 240029113))
        chain.add(Point(143178305, 240016953))
        chain.add(Point(142977934, 239996709))
        chain.add(Point(142778540, 239968413))
        chain.add(Point(142580448, 239932111))
        chain.add(Point(142383978, 239887863))
        chain.add(Point(142189449, 239835739))
        chain.add(Point(141997176, 239775824))
        chain.add(Point(141807472, 239708216))
        chain.add(Point(141620644, 239633024))
        chain.add(Point(141436996, 239550371))
        chain.add(Point(141256824, 239460389))
        chain.add(Point(141080422, 239363226))
        chain.add(Point(140908075, 239259039))
        chain.add(Point(140740063, 239147996))
        chain.add(Point(140576659, 239030279))
        chain.add(Point(140418127, 238906077))
        chain.add(Point(140264725, 238775592))
        chain.add(Point(140116701, 238639037))
        chain.add(Point(140045145, 238568188))
        chain.isClosed = true
        assertTrue(chain.areArcsInPlace())
        val originalPointCount = chain.size
        assertEquals(164, originalPointCount)
        chain.simplify(2000000)
        val simplifiedCount = chain.size
        assertTrue(chain.areArcsInPlace())
        assertTrue(simplifiedCount < originalPointCount)
        assertTrue(simplifiedCount <= 20)
    }

    @Test
    fun simplifyWithArcs() {
        run {
            val original = Polyline()
            original.add(Point(0, 0))
            original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
            original.add(Point(4000000, 0))
            original.add(Point(5000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(original.arcs.size, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertEquals(Point(2000000, 0), simplified.arcs[0].start)
            assertEquals(Point(3000000, 0), simplified.arcs[0].end)
            assertTrue(simplified.indexOf(Point(4000000, 0)) < 0)
            assertTrue(simplified.indexOf(Point(3000000, 0)) >= 0)
        }
        run {
            val original = Polyline()
            original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
            original.add(Point(3000000, 0))
            original.add(Point(4000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(1, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.areArcsInPlace())
            assertTrue(simplified.indexOf(Point(3000000, 0)) < 0)
            assertEquals(Point(0, 0), simplified.arcs[0].start)
            assertEquals(Point(2000000, 0), simplified.arcs[0].end)
        }
        run {
            val original = Polyline()
            original.add(Point(0, 0))
            original.add(Point(1000000, 0))
            original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
            original.add(Point(4000000, 0))
            original.add(Point(5000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var beforeArcs = original.arcs.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(beforeArcs, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.areArcsInPlace())
            assertEquals(Point(2000000, 0), simplified.arcs[0].start)
            assertEquals(Point(3000000, 0), simplified.arcs[0].end)
            assertTrue(simplified.indexOf(Point(4000000, 0)) < 0)
            assertTrue(simplified.indexOf(Point(5000000, 0)) >= 0)
        }
        run {
            val original = Polyline()
            original.add(Point(0, 0))
            original.add(Point(1000000, 0))
            original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(1, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.indexOf(Point(1000000, 0)) < 0)
            assertTrue(simplified.areArcsInPlace())
            assertEquals(Point(2000000, 0), simplified.arcs[0].start)
            assertEquals(Point(3000000, 0), simplified.arcs[0].end)
        }
        run {
            val original = Polyline()
            original.add(Point(0, 0))
            original.add(Point(1000000, 0))
            original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
            original.add(Point(4000000, 0))
            original.add(Point(5000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var beforeArcs = original.arcs.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(beforeArcs, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.areArcsInPlace())
            assertEquals(Point(2000000, 0), simplified.arcs[0].start)
            assertEquals(Point(3000000, 0), simplified.arcs[0].end)
            assertTrue(simplified.indexOf(Point(4000000, 0)) < 0)
            assertTrue(simplified.indexOf(Point(5000000, 0)) >= 0)
        }
        run {
            val original = Polyline()
            original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
            original.add(Point(3000000, 0))
            original.add(Point(4000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var beforeArcs = original.arcs.size
            var simplified = original.copy()
            simplified.simplify()
            assertTrue(simplified.arcs.size == beforeArcs || simplified.arcs.size == (beforeArcs - 1))
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.areArcsInPlace())
        }
        run {
            val original = Polyline()
            original.add(Point(0, 0))
            original.add(Point(1000000, 1))
            original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
            original.add(Point(4000000, 0))
            original.add(Point(5000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            val simplifiedZero = original.copy()
            simplifiedZero.simplify(0)
            assertEquals(beforePoints - 1, simplifiedZero.size)
            val simplifiedOne = original.copy()
            simplifiedOne.simplify(1)
            assertEquals(beforePoints - 2, simplifiedOne.size)
            assertEquals(original.arcs.size, simplifiedOne.arcs.size)
        }
        run {
            val original = Polyline()
            original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
            original.add(Arc(Point(2000000, 0), Point(3000000, 500000), Point(4000000, 0)), Arc.FINE_ERROR)
            assertTrue(original.areArcsInPlace())
            var beforeArcs = original.arcs.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(beforeArcs, simplified.arcs.size)
            assertTrue(simplified.areArcsInPlace())
            assertEquals(simplified.arcs[1].start, simplified.arcs[0].end)
            assertEquals(Point(0, 0), simplified.arcs[0].start)
            assertEquals(Point(4000000, 0), simplified.arcs[1].end)
        }
        run {
            val original = Polyline()
            original.add(Point(-1000000, 0))
            original.add(Arc(Point(0, 0), Point(500000, 500000), Point(1000000, 0)), Arc.FINE_ERROR)
            original.add(Arc(Point(1000000, 0), Point(1500000, -500000), Point(2000000, 0)), Arc.FINE_ERROR)
            original.add(Point(3000000, 0))
            original.add(Point(4000000, 0))
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var beforeArcs = original.arcs.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(beforeArcs, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.areArcsInPlace())
            assertTrue(simplified.indexOf(Point(-1000000, 0)) >= 0)
            assertTrue(simplified.indexOf(Point(4000000, 0)) >= 0)
        }
        run {
            val original = Polyline()
            original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
            original.add(Point(2500000, 0))
            original.add(Arc(Point(3000000, 0), Point(3500000, 500000), Point(4000000, 0)), Arc.FINE_ERROR)
            assertTrue(original.areArcsInPlace())
            var beforePoints = original.size
            var beforeArcs = original.arcs.size
            var simplified = original.copy()
            simplified.simplify()
            assertEquals(beforeArcs, simplified.arcs.size)
            assertTrue(simplified.size < beforePoints)
            assertTrue(simplified.areArcsInPlace())
            assertEquals(Point(2000000, 0), simplified.arcs[0].end)
            assertEquals(Point(3000000, 0), simplified.arcs[1].start)
        }
    }

    @Test
    fun selfIntersectingNoIntersectionOpenChain() {
        val chain = polyline(listOf(Point(0, 0), Point(1000, 0), Point(2000, 1000), Point(3000, 0)))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingNoIntersectionClosedChain() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0), Point(10000, 10000), Point(0, 10000)))
        chain.isClosed = true
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingCrossingSegments() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 10000), Point(10000, 0), Point(0, 10000)))
        val result = chain.selfCrossing()
        assertNotNull(result)
        assertEquals(0, result.ours)
        assertEquals(2, result.theirs)
    }

    @Test
    fun selfIntersectingClosedFigureEight() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 10000), Point(10000, 0), Point(0, 10000)))
        chain.isClosed = true
        assertTrue((chain.selfCrossing() != null))
    }

    @Test
    fun selfIntersectingVertexOnSegment() {
        val chain = polyline(listOf(Point(0, 0), Point(20000, 0), Point(20000, 10000), Point(10000, 0), Point(10000, -10000)))
        val result = chain.selfCrossing()
        assertNotNull(result)
        assertEquals(10000, result.at.x)
        assertEquals(0, result.at.y)
    }

    @Test
    fun selfIntersectingTwoSegments() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0)))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingSinglePoint() {
        val chain = Polyline()
        chain.add(Point(0, 0))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingAdjacentSegmentsIgnored() {
        val chain = polyline(listOf(Point(0, 0), Point(5000, 10000), Point(10000, 0), Point(15000, 10000), Point(20000, 0)))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingClosedTriangle() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0), Point(5000, 10000)))
        chain.isClosed = true
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingClosedLastFirstNotFalsePositive() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0), Point(10000, 10000), Point(0, 10000)))
        chain.isClosed = true
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingSpatiallyDistant() {
        val chain =
            polyline(
                listOf(
                    Point(0, 0),
                    Point(1000, 0),
                    Point(1000, 1000000),
                    Point(2000, 1000000),
                    Point(2000, 2000000),
                    Point(3000, 2000000),
                ),
            )
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingLargeNonIntersecting() {
        val chain = Polyline()
        for (i in 0 until 200) {
            chain.add(Point(i * 1000, (i % 2) * 5000))
        }
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingLargeWithCrossing() {
        val chain = Polyline()
        for (i in 0 until 50) {
            chain.add(Point(i * 1000, 0))
        }
        chain.add(Point(5000, 10000))
        chain.add(Point(5000, -10000))
        assertTrue((chain.selfCrossing() != null))
    }

    @Test
    fun collideSegSinglePointChain() {
        val chain = Polyline()
        chain.add(Point(23025000, 9475000))
        val seg = Segment(Point(24800000, 4650000), Point(28520000, 8370000))
        assertFalse(chain.collides(seg, 1179499))
    }

    @Test
    fun setPointOnSharedArcEnd() {
        for (shared in mutableListOf(0, circle2Arcs.size / 2)) {
            run {
                val chain = circle2Arcs.copy()
                assertTrue(chain.isSharedPoint(shared))
                chain.setPoint(shared, chain[shared] + Point(20000, 0))
                assertTrue(chain.areArcsInPlace())
                assertEquals(0, chain.arcs.size)
            }
        }
    }

    @Test
    fun splitArcOnItsFirstSegment() {
        fun mm(x: Double, y: Double) = Point((x * 1e6).rounded(), (y * 1e6).rounded())
        val outline = Polyline()
        outline.add(mm(-6.5, 0.0))
        outline.add(mm(6.5, 0.0))
        outline.add(Arc(mm(6.5, -2.4), mm(6.412132, -2.612132), mm(6.2, -2.7)))
        outline.add(Arc(mm(-6.2, -2.7), mm(-6.412132, -2.612132), mm(-6.5, -2.4)))
        outline.isClosed = true
        val start = outline.indexOf(mm(6.5, -2.4))
        assertTrue(start >= 0 && outline.isArcStart(start))
        fun between(chain: Polyline, index: Int) = (chain[index] + chain[index + 1]) / 2
        val inserted = outline.copy()
        inserted.insert(start + 1, between(outline, start))
        val removed = outline.copy()
        removed.remove(start + 1)
        val oneSegment = outline.copy()
        oneSegment.insert(start + 2, between(outline, start + 1))
        oneSegment.insert(start + 1, between(outline, start))
        for ((name, chain) in listOf(Pair("insert", inserted), Pair("remove", removed), Pair("one segment", oneSegment))) {
            run {
                assertTrue(chain.areArcsInPlace())
                assertEquals(2, chain.arcs.size)
                for (ii in 0 until chain.arcs.size) {
                    assertNotEquals(chain.arcs[ii].end, chain.arcs[ii].start)
                }
            }
        }
    }

    @Test
    fun insertIntoArcOfClosedChain() {
        val n = circle2Arcs.size
        assertTrue(circle2Arcs.isClosed && circle2Arcs.isSharedPoint(0))
        for (index in mutableListOf(n / 4, 3 * n / 4)) {
            run {
                val chain = circle2Arcs.copy()
                chain.insert(index, (chain[index - 1] + chain[index]) / 2)
                assertTrue(chain.areArcsInPlace())
                assertEquals(3, chain.arcs.size)
            }
        }
    }

    @Test
    fun closingArcLosesSharedIndex0() {
        val n = circle2Arcs.size
        assertTrue(circle2Arcs.isClosed && circle2Arcs.isSharedPoint(0))
        fun between(chain: Polyline, a: Int, b: Int) = (chain[a] + chain[b]) / 2
        val moved = circle2Arcs.copy()
        moved.setPoint(n / 4, moved[n / 4] + Point(20000, 0))
        val closingSegment = circle2Arcs.copy()
        closingSegment.insert(0, between(circle2Arcs, n - 1, 0))
        val firstSegment = circle2Arcs.copy()
        firstSegment.insert(1, between(circle2Arcs, 0, 1))
        val circle = circle1Arc.copy()
        circle.insert(0, between(circle1Arc, circle1Arc.size - 1, 0))
        for ((name, chain, arcs) in listOf(
            Triple("move", moved, 0),
            Triple("closing segment", closingSegment, 1),
            Triple("first segment", firstSegment, 1),
            Triple("full circle", circle, 0),
        )) {
            run {
                assertTrue(chain.areArcsInPlace())
                assertEquals(arcs, chain.arcs.size)
            }
        }
    }

    @Test
    fun moveCornerOfOneSegmentClosingArc() {
        fun mm(x: Double, y: Double) = Point((x * 1e6).rounded(), (y * 1e6).rounded())
        val chain = Polyline()
        chain.add(mm(0.0, 0.0))
        chain.add(Arc(mm(2.0, 0.0), mm(3.0, 1.0), mm(2.0, 2.0)))
        chain.add(Arc(mm(2.0, 2.0), mm(0.0, 2.0), mm(0.0, 0.0)))
        chain.isClosed = true
        chain.insert(5, (chain[4] + chain[5]) / 2)
        val last = chain.size - 1
        chain.insert(last, (chain[last - 1] + chain[last]) / 2)
        val corner = chain.indexOf(mm(2.0, 2.0))
        assertTrue(corner >= 0 && chain.isSharedPoint(corner))
        assertEquals(4, chain.arcs.size)
        chain.setPoint(corner, mm(2.1, 2.0))
        assertTrue(chain.areArcsInPlace())
        assertEquals(2, chain.arcs.size)
    }

    @Test
    fun editFullCircle() {
        val n = circle1Arc.size
        for (index in mutableListOf(0, 1, 2, n / 2, n - 1)) {
            run {
                var chain = circle1Arc.copy()
                val prev = if (index == 0) n - 1 else index - 1
                chain.insert(index, (chain[prev] + chain[index]) / 2)
                assertTrue(chain.areArcsInPlace())
                assertEquals(0, chain.arcs.size)
            }
            run {
                var chain = circle1Arc.copy()
                chain.remove(index)
                assertTrue(chain.areArcsInPlace())
                assertEquals(0, chain.arcs.size)
            }
        }
        run {
            var chain = circle1Arc.copy()
            chain.isClosed = false
            val last = chain.size - 1
            assertTrue(chain.isArcEnd(last))
            chain.insert(last, (chain[last - 1] + chain[last]) / 2)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
        }
    }

    @Test
    fun splitArcPiecesHoldTheirPoints() {
        fun mm(x: Double, y: Double) = Point((x * 1e6).rounded(), (y * 1e6).rounded())
        fun insertBefore(chain: Polyline, index: Int): Polyline {
            chain.insert(index, (chain[index - 1] + chain[index]) / 2)
            return chain
        }
        val loops = Polyline()
        loops.add(Arc(mm(0.0, 0.0), mm(4.0, 4.0), mm(8.0, 0.0)))
        loops.add(Arc(mm(8.0, 0.0), mm(4.0, -4.0), mm(0.0, 0.0)))
        loops.isClosed = true
        val secondStart = loops.indexOf(mm(8.0, 0.0))
        assertTrue(loops.isSharedPoint(secondStart))
        val step = (PI / 180).toDouble()
        val longArc = Polyline()
        longArc.add(Arc(mm(1.0, 0.0), mm(1.009, 0.0087), mm(cos(step), sin(step))))
        longArc.add(Arc(mm(cos(step), sin(step)), mm(-1.0, 0.0087), mm(1.0, 0.0)))
        longArc.isClosed = true
        val fine = Polyline()
        fine.add(Arc(Point(25000, 0), Point(-24148, 6470), Point(21651, -12500)))
        fine.isClosed = true
        assertEquals(Point(19652, -15551), (fine[10] + fine[11]) / 2)
        for ((name, chain) in listOf(
            Pair("one segment piece", insertBefore(loops, secondStart + 2)),
            Pair(
                "near full piece",
                insertBefore(
                    longArc,
                    longArc.size - 1,
                ),
            ),
            Pair("fine piece", insertBefore(fine, 11)),
        )) {
            run {
                assertTrue(chain.areArcsInPlace())
                for (ii in 0 until chain.size) {
                    for (arc in listOf(chain.firstArc(ii), chain.secondArc(ii))) {
                        if (arc < 0) {
                            continue
                        }
                        val piece = chain.arcs[arc]
                        val dist = (chain[ii] - piece.center).length.toDouble()
                        assertTrue(abs(dist - piece.radius) <= 1_000)
                    }
                }
            }
        }
    }

    @Test
    fun removeVertexSharedByTwoArcs() {
        val n = circle2Arcs.size
        for (index in mutableListOf(0, n / 2)) {
            run {
                assertTrue(circle2Arcs.isSharedPoint(index))
                val poly = PolygonSet()
                poly.addOutline(circle2Arcs.copy())
                poly.removeCorner(index)
                val chain = poly.outline(0)
                assertTrue(chain.areArcsInPlace())
                assertEquals(n - 1, chain.size)
                assertTrue(chain.indexOf(circle2Arcs[index]) < 0)
            }
        }
    }
}

/** Lines with arcs that meet, that lie apart and that are repeated. Each instance has lines of its own to change. */
private class SlcCases {
    private val arcCircle = Arc(Point(183450000, 128360000), Point(183850000, 128360000), Point(183450000, 128360000))
    private val arc0a = Arc(Point(183450000, 128360000), Point(183650000, 128560000), Point(183850000, 128360000))
    private val arc0b = Arc(Point(183850000, 128360000), Point(183650000, 128160000), Point(183450000, 128360000))
    private val arc1 = Arc(Point(183850000, 128360000), Point(183638550, 128640305), Point(183500000, 129204974))
    private val arc2 = Arc(Point(283450000, 228360000), Point(283650000, 228560000), Point(283850000, 228360000))
    private val arc3 = Arc(Point(0, 0), Point(24142136, 10000000), Point(0, 20000000))

    val circle1Arc = lineOfArcs(arcCircle).also { it.isClosed = true }
    val circle2Arcs = lineOfArcs(arc0a, arc0b).also { it.isClosed = true }
    val arcsCoincident = lineOfArcs(arc0a, arc1)
    val arcsCoincidentClosed = lineOfArcs(arc0a, arc1).also { it.isClosed = true }
    val arcsIndependent = lineOfArcs(arc0a, arc2)
    val duplicateArcs = lineOfArcs(arc0a, arc1, arc1)
    val arcAndPoint = lineOfArcs(arc0a).also { it.add(Point(233450000, 228360000)) }
    val arcsAndSegMixed = arcAndPoint.copy().also { it.add(arc2, Arc.FINE_ERROR) }
    val emptyChain = Polyline()
    val onePoint = polyline(listOf(Point(233450000, 228360000)))
    val twoPoints = polyline(listOf(Point(233450000, 228360000), Point(263450000, 258360000)))
    val threePoints = twoPoints.copy().also { it.add(Point(263450000, 308360000)) }
    val segAndArcCoincident = polyline(listOf(Point(0, 20000000))).also { it.add(arc3, Arc.FINE_ERROR) }

    private fun lineOfArcs(vararg arcs: Arc) = Polyline().also { line -> arcs.forEach { line.add(it, Arc.FINE_ERROR) } }
}

private class CloseToggleShapeCase(
    val ctxName: String,
    val chain: Polyline,
    val closed: Boolean,
    val shapeCount: Int,
    val pointCount: Int,
    val expectedShapeCount: Int,
    val expectedPointCount: Int,
)

private val closeToggleShapeCases = mutableListOf(
    CloseToggleShapeCase("Circle1Arc", SlcCases().circle1Arc, true, 1, 15, 1, 16),
    CloseToggleShapeCase("Circle2Arcs", SlcCases().circle2Arcs, true, 2, 16, 2, 17),
    CloseToggleShapeCase("ArcsCoincident", SlcCases().arcsCoincident, false, 2, 14, 3, 14),
    CloseToggleShapeCase("ArcsCoincidentClosed", SlcCases().arcsCoincidentClosed, true, 3, 14, 2, 14),
    CloseToggleShapeCase("ArcsIndependent", SlcCases().arcsIndependent, false, 3, 18, 4, 18),
    CloseToggleShapeCase("DuplicateArcs", SlcCases().duplicateArcs, false, 4, 20, 5, 20),
    CloseToggleShapeCase("ArcAndPoint", SlcCases().arcAndPoint, false, 2, 10, 3, 10),
    CloseToggleShapeCase("ArcsAndSegMixed", SlcCases().arcsAndSegMixed, false, 4, 19, 5, 19),
    CloseToggleShapeCase("OnePoint", SlcCases().onePoint, false, 0, 1, 0, 1),
    CloseToggleShapeCase("TwoPoints", SlcCases().twoPoints, false, 1, 2, 2, 2),
    CloseToggleShapeCase("ThreePoints", SlcCases().threePoints, false, 2, 3, 3, 3),
)

private class RemoveShapeCase(
    val ctxName: String,
    val chain: Polyline,
    val shapeCount: Int,
    val arcCount: Int,
    val removeIndex: Int,
    val expectedShapeCount: Int,
    val expectedArcCount: Int,
)

private val removeShapeCases = mutableListOf(
    RemoveShapeCase("Circle1Arc - 1st arc - index on start", SlcCases().circle1Arc, 1, 1, 0, 0, 0),
    RemoveShapeCase("Circle1Arc - 1st arc - index on mid", SlcCases().circle1Arc, 1, 1, 8, 0, 0),
    RemoveShapeCase("Circle1Arc - 1st arc - index on end", SlcCases().circle1Arc, 1, 1, 14, 0, 0),
    RemoveShapeCase("Circle1Arc - 1st arc - index on  -1", SlcCases().circle1Arc, 1, 1, -1, 0, 0),
    RemoveShapeCase("Circle1Arc - invalid index", SlcCases().circle1Arc, 1, 1, 15, 1, 1),
    RemoveShapeCase("Circle2Arcs - 1st arc - index on start", SlcCases().circle2Arcs, 2, 2, 0, 2, 1),
    RemoveShapeCase("Circle2Arcs - 1st arc - index on mid", SlcCases().circle2Arcs, 2, 2, 3, 2, 1),
    RemoveShapeCase("Circle2Arcs - 1st arc - index on end", SlcCases().circle2Arcs, 2, 2, 7, 2, 1),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on start", SlcCases().circle2Arcs, 2, 2, 8, 2, 1),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on mid", SlcCases().circle2Arcs, 2, 2, 11, 2, 1),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on end", SlcCases().circle2Arcs, 2, 2, 15, 2, 1),
    RemoveShapeCase("Circle2Arcs - 2nd arc - index on  -1", SlcCases().circle2Arcs, 2, 2, -1, 2, 1),
    RemoveShapeCase("Circle2Arcs - invalid index", SlcCases().circle2Arcs, 2, 2, 16, 2, 2),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on start", SlcCases().arcsCoincident, 2, 2, 0, 1, 1),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on mid", SlcCases().arcsCoincident, 2, 2, 3, 1, 1),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on end", SlcCases().arcsCoincident, 2, 2, 7, 1, 1),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on start", SlcCases().arcsCoincident, 2, 2, 8, 1, 1),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on mid", SlcCases().arcsCoincident, 2, 2, 10, 1, 1),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on end", SlcCases().arcsCoincident, 2, 2, 13, 1, 1),
    RemoveShapeCase("ArcsCoinc. - 2nd arc - idx on  -1", SlcCases().arcsCoincident, 2, 2, -1, 1, 1),
    RemoveShapeCase("ArcsCoinc. - invalid idx", SlcCases().arcsCoincident, 2, 2, 14, 2, 2),
    RemoveShapeCase("ArcsCoinc. - 1st arc - idx on start", SlcCases().arcsCoincident, 2, 2, 0, 1, 1),
    RemoveShapeCase("A.Co.Closed - 1st arc - idx on start", SlcCases().arcsCoincidentClosed, 3, 2, 1, 2, 1),
    RemoveShapeCase("A.Co.Closed - 1st arc - idx on mid", SlcCases().arcsCoincidentClosed, 3, 2, 3, 2, 1),
    RemoveShapeCase("A.Co.Closed - 1st arc - idx on end", SlcCases().arcsCoincidentClosed, 3, 2, 7, 2, 1),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on start", SlcCases().arcsCoincidentClosed, 3, 2, 8, 2, 1),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on mid", SlcCases().arcsCoincidentClosed, 3, 2, 10, 2, 1),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on end", SlcCases().arcsCoincidentClosed, 3, 2, 13, 2, 1),
    RemoveShapeCase("A.Co.Closed - 2nd arc - idx on  -1", SlcCases().arcsCoincidentClosed, 3, 2, -1, 2, 1),
    RemoveShapeCase("A.Co.Closed - invalid idx", SlcCases().arcsCoincidentClosed, 3, 2, 14, 3, 2),
    RemoveShapeCase("ArcsIndep. - 1st arc - idx on start", SlcCases().arcsIndependent, 3, 2, 0, 1, 1),
    RemoveShapeCase("ArcsIndep. - 1st arc - idx on mid", SlcCases().arcsIndependent, 3, 2, 3, 1, 1),
    RemoveShapeCase("ArcsIndep. - 1st arc - idx on end", SlcCases().arcsIndependent, 3, 2, 8, 1, 1),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on start", SlcCases().arcsIndependent, 3, 2, 9, 1, 1),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on mid", SlcCases().arcsIndependent, 3, 2, 12, 1, 1),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on end", SlcCases().arcsIndependent, 3, 2, 17, 1, 1),
    RemoveShapeCase("ArcsIndep. - 2nd arc - idx on  -1", SlcCases().arcsIndependent, 3, 2, -1, 1, 1),
    RemoveShapeCase("ArcsIndep. - invalid idx", SlcCases().arcsIndependent, 3, 2, 18, 3, 2),
    RemoveShapeCase("Dup.Arcs - 1st arc - idx on start", SlcCases().duplicateArcs, 4, 3, 0, 3, 2),
    RemoveShapeCase("Dup.Arcs - 1st arc - idx on mid", SlcCases().duplicateArcs, 4, 3, 3, 3, 2),
    RemoveShapeCase("Dup.Arcs - 1st arc - idx on end", SlcCases().duplicateArcs, 4, 3, 7, 3, 2),
    RemoveShapeCase("Dup.Arcs - 2nd arc - idx on start", SlcCases().duplicateArcs, 4, 3, 8, 3, 2),
    RemoveShapeCase("Dup.Arcs - 2nd arc - idx on mid", SlcCases().duplicateArcs, 4, 3, 10, 3, 2),
    RemoveShapeCase("Dup.Arcs - 2nd arc - idx on end", SlcCases().duplicateArcs, 4, 3, 13, 3, 2),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on start", SlcCases().duplicateArcs, 4, 3, 14, 2, 2),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on mid", SlcCases().duplicateArcs, 4, 3, 17, 2, 2),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on end", SlcCases().duplicateArcs, 4, 3, 19, 2, 2),
    RemoveShapeCase("Dup.Arcs - 3rd arc - idx on  -1", SlcCases().duplicateArcs, 4, 3, -1, 2, 2),
    RemoveShapeCase("Dup.Arcs - invalid idx", SlcCases().duplicateArcs, 4, 3, 20, 4, 3),
    RemoveShapeCase("Arcs Mixed - 1st arc - idx on start", SlcCases().arcsAndSegMixed, 4, 2, 0, 2, 1),
    RemoveShapeCase("Arcs Mixed - 1st arc - idx on mid", SlcCases().arcsAndSegMixed, 4, 2, 3, 2, 1),
    RemoveShapeCase("Arcs Mixed - 1st arc - idx on end", SlcCases().arcsAndSegMixed, 4, 2, 8, 2, 1),
    RemoveShapeCase("Arcs Mixed - Straight segment", SlcCases().arcsAndSegMixed, 4, 2, 9, 3, 2),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on start", SlcCases().arcsAndSegMixed, 4, 2, 10, 2, 1),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on mid", SlcCases().arcsAndSegMixed, 4, 2, 14, 2, 1),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on end", SlcCases().arcsAndSegMixed, 4, 2, 18, 2, 1),
    RemoveShapeCase("Arcs Mixed - 2nd arc - idx on  -1", SlcCases().arcsAndSegMixed, 4, 2, -1, 2, 1),
    RemoveShapeCase("Arcs Mixed - invalid idx", SlcCases().arcsAndSegMixed, 4, 2, 19, 4, 2),
)
