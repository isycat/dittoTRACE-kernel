package dittotrace.geometry

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChamferTest {
    private val across = Segment(Point(0, 0), Point(1000, 0))
    private val down = Segment(Point(0, 0), Point(0, 1000))
    private val shortDown = Segment(Point(0, 0), Point(0, 100))

    @Test
    fun simpleChamferAtOrigin() = check(
        chamfer(across, down, 10, 10),
        Segment(Point(10, 0), Point(0, 10)),
        Segment(Point(10, 0), Point(1000, 0)),
        Segment(Point(0, 10), Point(0, 1000)),
    )

    @Test
    fun simpleChamferNotAtOrigin() = check(
        chamfer(Segment(Point(1000, 1000), Point(2000, 1000)), Segment(Point(1000, 1000), Point(1000, 2000)), 10, 10),
        Segment(Point(1010, 1000), Point(1000, 1010)),
        Segment(Point(1010, 1000), Point(2000, 1000)),
        Segment(Point(1000, 1010), Point(1000, 2000)),
    )

    @Test
    fun asymmetricChamfer() = check(
        chamfer(across, down, 10, 100),
        Segment(Point(10, 0), Point(0, 100)),
        Segment(Point(10, 0), Point(1000, 0)),
        Segment(Point(0, 100), Point(0, 1000)),
    )

    @Test
    fun chamferFullLength() = check(
        chamfer(across, shortDown, 100, 100),
        Segment(Point(100, 0), Point(0, 100)),
        Segment(Point(100, 0), Point(1000, 0)),
        null,
    )

    @Test
    fun chamferOverFullLength() = assertNull(chamfer(across, shortDown, 150, 150))

    @Test
    fun fullSideChamferedRectKeepsItsInflation() {
        val corners = listOf(
            ChamferedCorners(topLeft = true),
            ChamferedCorners(topRight = true),
            ChamferedCorners(bottomRight = true),
            ChamferedCorners(bottomLeft = true),
        )
        for (corner in corners) {
            fun pad(inflation: Int) = PolygonSet().apply {
                addRoundedRectangle(
                    Point.ZERO,
                    Point(750_000, 350_000),
                    0,
                    MAX_ERROR,
                    ErrorSide.INSIDE,
                    chamferRatio = 1.0,
                    chamfered = corner,
                    inflation = inflation,
                )
            }.outline(0)
            val pad = pad(0)
            val closest = pad(CLEARANCE).points.toList().minOf { sqrt(pad.squaredDistanceTo(it, false).toDouble()) }
            assertTrue(closest >= CLEARANCE - MAX_ERROR, "$corner comes within $closest")
        }
    }

    private fun check(cut: CornerCut<Segment>?, piece: Segment, first: Segment?, second: Segment?) {
        assertNotNull(cut)
        assertTrue(haveSameEnds(piece, cut.piece))
        assertTrue(first?.let { haveSameEnds(it, assertNotNull(cut.first)) } ?: (cut.first == null))
        assertTrue(second?.let { haveSameEnds(it, assertNotNull(cut.second)) } ?: (cut.second == null))
    }

    private companion object {
        const val CLEARANCE = 500_000
        const val MAX_ERROR = 5_000
    }
}
