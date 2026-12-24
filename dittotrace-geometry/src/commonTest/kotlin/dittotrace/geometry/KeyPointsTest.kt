package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals

class KeyPointsTest {
    @Test
    fun simpleOvalVertical() {
        val expected = setOf(
            KeyPoint(Point(0, 0), KeyPointKind.CENTER),
            KeyPoint(Point(0, 1500), KeyPointKind.QUADRANT),
            KeyPoint(Point(0, -1500), KeyPointKind.QUADRANT),
            KeyPoint(Point(500, 0), KeyPointKind.MIDDLE),
            KeyPoint(Point(-500, 0), KeyPointKind.MIDDLE),
            KeyPoint(Point(0, 1000), KeyPointKind.CENTER),
            KeyPoint(Point(0, -1000), KeyPointKind.CENTER),
            KeyPoint(Point(500, 1000), KeyPointKind.END),
            KeyPoint(Point(500, -1000), KeyPointKind.END),
            KeyPoint(Point(-500, 1000), KeyPointKind.END),
            KeyPoint(Point(-500, -1000), KeyPointKind.END),
        )
        assertEquals(expected, ThickSegment(Segment(Point(0, -1000), Point(0, 1000)), 1000).keyPoints().toSet())
    }

    @Test
    fun simpleOvalHorizontal() {
        val expected = setOf(
            KeyPoint(Point(0, 0), KeyPointKind.CENTER),
            KeyPoint(Point(0, 500), KeyPointKind.MIDDLE),
            KeyPoint(Point(0, -500), KeyPointKind.MIDDLE),
            KeyPoint(Point(1500, 0), KeyPointKind.QUADRANT),
            KeyPoint(Point(-1500, 0), KeyPointKind.QUADRANT),
            KeyPoint(Point(1000, 0), KeyPointKind.CENTER),
            KeyPoint(Point(-1000, 0), KeyPointKind.CENTER),
            KeyPoint(Point(1000, 500), KeyPointKind.END),
            KeyPoint(Point(1000, -500), KeyPointKind.END),
            KeyPoint(Point(-1000, 500), KeyPointKind.END),
            KeyPoint(Point(-1000, -500), KeyPointKind.END),
        )
        assertEquals(expected, ThickSegment(Segment(Point(-1000, 0), Point(1000, 0)), 1000).keyPoints().toSet())
    }

    @Test
    fun simpleOval45Degrees() {
        val expected = setOf(
            KeyPoint(Point(0, 0), KeyPointKind.CENTER),
            KeyPoint(Point(1414, -1414), KeyPointKind.END),
            KeyPoint(Point(-1414, 1414), KeyPointKind.END),
            KeyPoint(Point(354, 354), KeyPointKind.MIDDLE),
            KeyPoint(Point(-354, -354), KeyPointKind.MIDDLE),
            KeyPoint(Point(-1414, 707), KeyPointKind.END),
            KeyPoint(Point(1414, -707), KeyPointKind.END),
            KeyPoint(Point(-707, 1414), KeyPointKind.END),
            KeyPoint(Point(707, -1414), KeyPointKind.END),
            KeyPoint(Point(1061, -1061), KeyPointKind.CENTER),
            KeyPoint(Point(-1061, 1061), KeyPointKind.CENTER),
            KeyPoint(Point(-1061 - 500, 1061), KeyPointKind.QUADRANT),
            KeyPoint(Point(-1061, 1061 + 500), KeyPointKind.QUADRANT),
            KeyPoint(Point(1061 + 500, -1061), KeyPointKind.QUADRANT),
            KeyPoint(Point(1061, -1061 - 500), KeyPointKind.QUADRANT),
        )
        assertEquals(
            expected,
            ThickSegment(Segment(Point(-1500, 0).rotated(Angle.EIGHTH), Point(1500, 0).rotated(Angle.EIGHTH)), 1000).keyPoints().toSet(),
        )
    }
}
