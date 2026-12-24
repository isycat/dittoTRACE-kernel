package dittotrace.geometry

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletTest {
    @Test
    fun squareFillet() {
        for (testCase in squareFilletCases) {
            testSquareFillet(testCase.squareSize, testCase.radius, testCase.error)
        }
    }

    @Test
    fun squareConcaveFillet() {
        for (testCase in squareFilletCases) {
            testConcaveSquareFillet(testCase.squareSize, testCase.radius, testCase.error)
        }
    }
}

private fun testFilletSegmentConstraints(seg: Segment, radCentre: Point, radius: Int, error: Int) {
    val diffA = radCentre - seg.a
    val diffB = radCentre - seg.b
    val diffC = radCentre - seg.center
    assertTrue(diffA.length in radius - (1)..radius)
    assertTrue(diffB.length in radius - (1)..radius)
    assertTrue(diffC.length in radius - (error + 1)..radius)
    assertTrue(abs(abs((Angle.of(diffC) - Angle.of(seg.a - seg.b)).normalized180().degrees) - 90.0) <= 9.0)
}

private fun testSquareFillet(squareSize: Int, radius: Int, error: Int) {
    val start = -squareSize / 2
    val filleted = polygonsOf(squareAt(start, start, squareSize)).filleted(radius, error)
    assertEquals(1, filleted.outlineCount)
    val radCentre = Point(squareSize / 2 - radius, squareSize / 2 - radius)
    val sides = filleted.segments().filter { side -> listOf(side.a, side.b).all { it.x >= 0 && it.y >= 0 } }
    assertTrue(sides.isNotEmpty())
    for (side in sides) testFilletSegmentConstraints(side, radCentre, radius, error)
}

private fun testConcaveSquareFillet(squareSize: Int, radius: Int, error: Int) {
    val half = squareSize / 2
    val outline = polylineOf(
        0 to 0,
        0 to half,
        half to half,
        half to squareSize,
        squareSize to squareSize,
        squareSize to 0,
        closed = true,
    )
    val filleted = polygonsOf(outline).filleted(radius, error)
    assertEquals(1, filleted.outlineCount)
    val radCentre = Point(squareSize / 2 - radius, squareSize / 2 + radius)
    val sides = filleted.segments().filter { side -> listOf(side.a, side.b).all { (it - radCentre).length < radius + 1 } }
    assertTrue(sides.isNotEmpty())
    for (side in sides) testFilletSegmentConstraints(side, radCentre, radius, error)
}

private class SquareFilletTestCase(val squareSize: Int, val radius: Int, val error: Int)

private val squareFilletCases = mutableListOf(
    SquareFilletTestCase(1000, 120, 10),
    SquareFilletTestCase(1000, 10, 1),
    SquareFilletTestCase(1000, 10, 5),
    SquareFilletTestCase(70000, 1000, 1),
)
