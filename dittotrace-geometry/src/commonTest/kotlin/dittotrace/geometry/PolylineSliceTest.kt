package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PolylineSliceTest {
    @Test
    fun slice() {
        val case = SliceCase()
        sliceBetweenArcs(case)
        sliceFromFirstArcToSecond(case)
        sliceEndOfFirstArc(case)
        sliceFromFirstArcToStartOfSecond(case)
        sliceStraightEnd(case)
        sliceOnePoint()
        sliceTwoPoints()
        sliceWholeSecondArc(case)
        sliceEndOfSecondArc(case)
        sliceLoneArc(case)
        sliceInsideArc(case)
        sliceOneArcPoint(case)
    }
}

/** A line with two arcs and a segment between them. */
private class SliceCase {
    val targetSegment = Segment(Point(200000, 0), Point(300000, 0))
    val firstArc = Arc.about(Point(200000, 0), Point(300000, 0), Angle.HALF)
    val secondArc = Arc.about(Point(-200000, -200000), Point(-300000, -100000), -Angle.HALF)
    val tol = Arc.FINE_ERROR
    val chain = polyline(listOf(Point(0, 0), Point(0, 100000), Point(100000, 0)))

    init {
        assertEquals(3, chain.size)
        chain.add(firstArc, Arc.FINE_ERROR)
        assertEquals(10, chain.size)
        chain.add(targetSegment.a)
        chain.add(targetSegment.b)
        assertEquals(12, chain.size)
        chain.add(secondArc, Arc.FINE_ERROR)
        assertEquals(20, chain.size)
        assertTrue(chain.areArcsInPlace())
    }
}

private fun sliceBetweenArcs(case: SliceCase) {
    var sliceResult = case.chain.slice(9, 18, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    val expectedSliceArc0 = Arc.ofCenter(case.secondArc.start, case.chain[18], case.secondArc.center, case.secondArc.isClockwise)
    assertEquals(expectedSliceArc0.start, sliceResult.arcs[0].start)
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, case.tol))
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.end, case.tol))
    assertEquals(10, sliceResult.size)
    assertEquals(case.firstArc.end, sliceResult[0])
    assertEquals(case.targetSegment.a, sliceResult[1])
    assertEquals(case.targetSegment.b, sliceResult[2])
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

private fun sliceFromFirstArcToSecond(case: SliceCase) {
    var sliceResult = case.chain.slice(5, 12, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    val expectedSliceArc0 = Arc.ofCenter(case.chain[5], case.firstArc.end, case.firstArc.center, case.firstArc.isClockwise)
    assertEquals(expectedSliceArc0.end, sliceResult.arcs[0].end)
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, case.tol))
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.start, case.tol))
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
    assertEquals(case.targetSegment.a, sliceResult[5])
    assertEquals(case.targetSegment.b, sliceResult[6])
    assertEquals(case.secondArc.start, sliceResult[7])
}

private fun sliceEndOfFirstArc(case: SliceCase) {
    var sliceResult = case.chain.slice(3, 9, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    var sliceArc0 = sliceResult.arcs[0]
    assertEquals(sliceArc0.end, case.firstArc.end)
    assertEquals(sliceArc0.mid, case.firstArc.mid)
    assertEquals(sliceArc0.end, case.firstArc.end)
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

private fun sliceFromFirstArcToStartOfSecond(case: SliceCase) {
    var sliceResult = case.chain.slice(3, 12, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    var sliceArc0 = sliceResult.arcs[0]
    assertEquals(sliceArc0.end, case.firstArc.end)
    assertEquals(sliceArc0.mid, case.firstArc.mid)
    assertEquals(sliceArc0.end, case.firstArc.end)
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
    assertEquals(case.targetSegment.a, sliceResult[7])
    assertEquals(case.targetSegment.b, sliceResult[8])
    assertEquals(case.secondArc.start, sliceResult[9])
}

private fun sliceStraightEnd(case: SliceCase) {
    var chainCopy = case.chain.copy()
    chainCopy.add(Point(400000, 400000))
    var sliceResult = chainCopy.slice(11, chainCopy.lastIndex, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(Point(400000, 400000), sliceResult.last())
}

private fun sliceOnePoint() {
    var chainCopy = SlcCases().onePoint
    var sliceResult = chainCopy.slice(0, chainCopy.lastIndex, Arc.FINE_ERROR)
    assertEquals(1, sliceResult.size)
    assertEquals(Point(233450000, 228360000), sliceResult[0])
    assertEquals(Point(233450000, 228360000), sliceResult.last())
}

private fun sliceTwoPoints() {
    var chainCopy = SlcCases().twoPoints
    var sliceResult = chainCopy.slice(0, chainCopy.lastIndex, Arc.FINE_ERROR)
    assertEquals(2, sliceResult.size)
    assertEquals(Point(233450000, 228360000), sliceResult[0])
    assertEquals(Point(263450000, 258360000), sliceResult[1])
    assertEquals(Point(263450000, 258360000), sliceResult.last())
}

private fun sliceWholeSecondArc(case: SliceCase) {
    var sliceResult = case.chain.slice(12, 19, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    var sliceArc0 = sliceResult.arcs[0]
    assertEquals(sliceArc0.end, case.secondArc.end)
    assertEquals(sliceArc0.mid, case.secondArc.mid)
    assertEquals(sliceArc0.end, case.secondArc.end)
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

private fun sliceEndOfSecondArc(case: SliceCase) {
    var sliceResult = case.chain.slice(16, 19, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    val expectedSliceArc0 = Arc.ofCenter(case.chain[16], case.secondArc.end, case.secondArc.center, case.secondArc.isClockwise)
    assertEquals(expectedSliceArc0.end, sliceResult.arcs[0].end)
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, case.tol))
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.start, case.tol))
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

private fun sliceLoneArc(case: SliceCase) {
    val chain10 = Polyline()
    chain10.add(case.firstArc, Arc.FINE_ERROR)
    var sliceResult = chain10.slice(3, 6, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    val expectedSliceArc0 = Arc.ofCenter(chain10[3], case.firstArc.end, case.firstArc.center, case.firstArc.isClockwise)
    assertEquals(expectedSliceArc0.end, sliceResult.arcs[0].end)
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.mid, case.tol))
    assertTrue(sliceResult.arcs[0].collides(expectedSliceArc0.start, case.tol))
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

private fun sliceInsideArc(case: SliceCase) {
    var sliceResult = case.chain.slice(14, 16, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(1, sliceResult.arcs.size)
    assertEquals(3, sliceResult.size)
    assertEquals(case.chain[14], sliceResult.arcs[0].start)
    assertEquals(case.chain[16], sliceResult.arcs[0].end)
    assertTrue(sliceResult.arcs[0].collides(case.chain[15], case.tol))
    assertTrue(sliceResult.isArcStart(0))
    assertTrue(sliceResult.isArcEnd(2))
}

private fun sliceOneArcPoint(case: SliceCase) {
    var sliceResult = case.chain.slice(15, 15, Arc.FINE_ERROR)
    assertTrue(sliceResult.areArcsInPlace())
    assertEquals(0, sliceResult.arcs.size)
    assertEquals(1, sliceResult.size)
    assertEquals(case.chain[15], sliceResult[0])
}
