package dittotrace.geometry

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertTrue

class BezierTest {
    private val curve = Bezier(RealPoint(0.0, 0.0), RealPoint(30.0, 90.0), RealPoint(70.0, -40.0), RealPoint(100.0, 0.0))

    @Test
    fun splitPreservesEndpoints() {
        val (left, right) = curve.split(0.35)
        assertSame(curve.start, left.start)
        assertSame(curve.at(0.35), left.end)
        assertSame(left.end, right.start)
        assertSame(curve.end, right.end)
    }

    @Test
    fun subCurvePreservesOriginalParameterization() {
        val part = curve.part(0.2, 0.8)
        assertSame(curve.at(0.2), part.start)
        assertSame(curve.at(0.8), part.end)
        assertSame(curve.at(0.5), part.at(0.5))
    }

    @Test
    fun curvesWithTwoInflectionsStayWithinTheError() {
        val curves = listOf(
            Bezier(RealPoint(0.0, 0.0), RealPoint(3e6, 4e6), RealPoint(-2e6, 4e6), RealPoint(1e6, 1e5)),
            Bezier(RealPoint(0.0, 0.0), RealPoint(2e6, 3e6), RealPoint(1e6, -3e6), RealPoint(3e6, 0.0)),
            Bezier(RealPoint(0.0, 0.0), RealPoint(5e6, 1e6), RealPoint(-3e6, 1.2e6), RealPoint(2e6, 2e6)),
        )
        for (curve in curves) {
            val line = curve.toPoints(1000.0)
            for (i in 0..200) {
                val p = curve.at(i / 200.0)
                assertTrue(line.zipWithNext().minOf { (a, b) -> distance(p, a, b) } < 2000.0)
            }
        }
    }

    private fun distance(p: RealPoint, a: RealPoint, b: RealPoint): Double {
        val along = b - a
        val t = ((p - a).dot(along) / along.squaredLength).coerceIn(0.0, 1.0)
        return hypot(a.x + along.x * t - p.x, a.y + along.y * t - p.y)
    }

    private fun assertSame(expected: RealPoint, actual: RealPoint) =
        assertTrue(abs(expected.x - actual.x) < 1e-9 && abs(expected.y - actual.y) < 1e-9)
}
