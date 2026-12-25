package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EllipseToBezierTest {
    @Test
    fun ellipseToBezier() {
        for (c in ellipseToBezierCases) {
            val out = c.input
            assertEquals(out.size, c.expected.size)
            for (i in 0 until out.size) {
                assertTrue((c.expected[i].start - out[i].start).length <= MAX_ERROR)
                assertTrue((c.expected[i].firstControl - out[i].firstControl).length <= MAX_ERROR)
                assertTrue((c.expected[i].secondControl - out[i].secondControl).length <= MAX_ERROR)
                assertTrue((c.expected[i].end - out[i].end).length <= MAX_ERROR)
            }
        }
    }
}

private const val MAX_ERROR = 0.01
private class EllipseToBezierCase(val name: String, val input: List<Bezier>, val expected: List<Bezier>)

/** A curve from the coordinates of its four points. */
private fun curve(vararg at: Double) =
    Bezier(RealPoint(at[0], at[1]), RealPoint(at[2], at[3]), RealPoint(at[4], at[5]), RealPoint(at[6], at[7]))

private fun ellipse(center: RealPoint, major: RealPoint, ratio: Double, start: Angle, end: Angle): List<Bezier> =
    ellipseBeziers(center, major.length, major.length * ratio, Angle.of(major), start, end)

private val ellipseToBezierCases = mutableListOf(
    EllipseToBezierCase(
        "full circle",
        ellipse(RealPoint(0.0, 0.0), RealPoint(100.0, 0.0), 1.0, Angle.ZERO, Angle.FULL),
        mutableListOf(
            curve(100.0, 0.0, 100.0, -55.22847498307934, 55.228474983079344, -100.0, 0.0, -100.0),
            curve(0.0, -100.0, -55.22847498307934, -100.0, -100.0, -55.228474983079344, -100.0, 0.0),
            curve(-100.0, 0.0, -100.0, 55.22847498307934, -55.228474983079344, 100.0, 0.0, 100.0),
            curve(0.0, 100.0, 55.22847498307934, 100.0, 100.0, 55.228474983079344, 100.0, 0.0),
        ),
    ),
    EllipseToBezierCase(
        "ellipse",
        ellipse(RealPoint(0.0, 0.0), RealPoint(-100.0, 0.0), 0.5, Angle.ZERO, Angle.FULL),
        mutableListOf(
            curve(-100.0, 0.0, -100.0, 27.61423749153967, -55.228474983079344, 50.0, 0.0, 50.0),
            curve(0.0, 50.0, 55.22847498307934, 50.0, 100.0, 27.614237491539672, 100.0, 0.0),
            curve(100.0, 0.0, 100.0, -27.61423749153967, 55.228474983079344, -50.0, 0.0, -50.0),
            curve(0.0, -50.0, -55.22847498307934, -50.0, -100.0, -27.614237491539672, -100.0, 0.0),
        ),
    ),
    EllipseToBezierCase(
        "arc1",
        ellipse(RealPoint(0.0, 0.0), RealPoint(100.0, 0.0), 0.5, Angle.HALF, Angle.FULL),
        mutableListOf(
            curve(-100.0, 0.0, -100.0, 27.61423749153967, -55.228474983079344, 50.0, 0.0, 50.0),
            curve(0.0, 50.0, 55.22847498307934, 50.0, 100.0, 27.614237491539672, 100.0, 0.0),
        ),
    ),
    EllipseToBezierCase(
        "arc2",
        ellipse(RealPoint(223.0, 165.0), RealPoint(372.0, 634.0), 0.96, Angle.ofRadians(4.437), Angle.ofRadians(0.401)),
        mutableListOf(
            curve(-463.86, 336.27, -389.81, 608.33, -170.75, 818.49, 99.52, 876.73),
            curve(99.52, 876.73, 369.80, 934.98, 643.36, 831.0, 803.07, 609.31),
        ),
    ),
    EllipseToBezierCase(
        "arc3",
        ellipse(RealPoint(112.75, 490.24), RealPoint(304.54, 129.16), 7.14, Angle.ofRadians(1.90), Angle.ofRadians(1.09)),
        mutableListOf(
            curve(886.98, -1609.17, 608.61, -1333.45, 110.16, -394.92, -305.88, 636.89),
            curve(-305.88, 636.89, -721.93, 1668.69, -940.88, 2509.32, -829.87, 2648.63),
            curve(-829.87, 2648.63, -718.85, 2787.95, -308.47, 2187.55, 152.23, 1211.78),
            curve(152.23, 1211.78, 612.93, 236.01, 996.95, -846.11, 1071.24, -1377.92),
        ),
    ),
)
