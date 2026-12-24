package dittotrace.geometry

import dittotrace.testkit.assertClose
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolygonArcsTest {
    @Test
    fun testSimplify() {
        fun arcsEitherWay(set: PolygonSet) = set.arcs.map { setOf(it, it.reversed) }.toSet()
        for (sample in listOf(PolygonSamples.curvedWithHoles, PolygonSamples.wrapping)) {
            val set = sample.copy()
            repeat(3) {
                set.simplify()
                assertTrue(set.areArcsInPlace())
                assertEquals(sample.area, set.area)
                assertEquals(sample.arcCount, set.arcCount)
                assertEquals(arcsEitherWay(sample), arcsEitherWay(set))
            }
        }
    }

    @Test
    fun testIntersectUnion() {
        val first = PolygonSamples.curvedWithHoles.also { it.forgetArcs() }
        val second = PolygonSamples.overlapping.also { it.forgetArcs() }
        val common = first.copy().also { it.intersect(second) }
        val union = first.copy().also { it.unite(second) }
        listOf(first, second, common, union).forEach { assertTrue(it.areArcsInPlace()) }
        assertClose(first.area + second.area - common.area, union.area, 0.01)
    }

    @Test
    fun testClearArcs() {
        for (set in listOf(PolygonSamples.curvedWithHoles, PolygonSamples.overlapping, PolygonSamples.manyCurvedWithHoles)) {
            val area = set.area
            set.forgetArcs()
            assertTrue(set.areArcsInPlace())
            assertEquals(area, set.area)
            assertEquals(0, set.arcCount)
        }
    }
}
