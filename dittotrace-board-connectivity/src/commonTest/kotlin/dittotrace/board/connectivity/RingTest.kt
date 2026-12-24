package dittotrace.board.connectivity

import dittotrace.board.ItemKey
import dittotrace.board.PadStack
import dittotrace.board.UnusedRings
import dittotrace.geometry.Point
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val INNER = listOf(Layer.IN_1, Layer.IN_2)

class RingTest {
    private val stack = PadStack(round(1.0), round(0.5).drill()).copy(unusedRings = UnusedRings.KEEP_ENDS)

    private fun Connectivity.hasOnlyEndRings(key: ItemKey) =
        hasRing(key, Layer.FRONT_COPPER) && hasRing(key, Layer.BACK_COPPER) && INNER.none { hasRing(key, it) }

    @Test
    fun padsOfOneFootprintNeedNoInnerRingsForEachOther() {
        val joined = Connectivity.of(boardOf(footprint(pad(Point.ZERO, stack = stack), pad(Point.ZERO, stack = stack))))
        assertTrue(joined.hasOnlyEndRings(padKey(0)))
        assertTrue(joined.hasOnlyEndRings(padKey(0, 1)))
    }

    @Test
    fun padsOfTwoFootprintsNeedNoInnerRingsForEachOther() {
        val joined = Connectivity.of(boardOf(footprint(pad(Point.ZERO, stack = stack)), footprint(pad(Point.ZERO, stack = stack))))
        assertTrue(joined.hasOnlyEndRings(padKey(0)))
        assertTrue(joined.hasOnlyEndRings(padKey(1)))
    }

    @Test
    fun viaOnTheWideFrontOfAPadHasNoInnerRings() {
        val shapes = mapOf(Layer.FRONT_COPPER to round(5.0), PadStack.INNER to round(3.0), Layer.BACK_COPPER to round(5.0))
        val wide = PadStack(shapes, PadStack.Mode.FRONT_INNER_BACK, round(2.5).drill(), unusedRings = UnusedRings.KEEP_ENDS)
        val via = via(mm(2.2), rings = UnusedRings.KEEP_ENDS)
        val joined = Connectivity.of(boardOf(footprint(pad(Point.ZERO, stack = wide)), via))
        assertTrue(joined.isJoined(ItemKey(1), Layer.FRONT_COPPER) { it is Node.PadNode })
        assertTrue(joined.hasOnlyEndRings(ItemKey(1)))
        assertTrue(joined.hasOnlyEndRings(padKey(0)))
    }

    @Test
    fun viaKeepsTheRingWhereItsTrackIs() {
        val via = via(Point.ZERO, rings = UnusedRings.KEEP_ENDS)
        val joined = Connectivity.of(boardOf(via, track(Point.ZERO, mm(5.0), Layer.IN_1)))
        assertTrue(joined.isJoined(ItemKey(0), Layer.IN_1) { it is Node.TrackNode })
        assertTrue(joined.hasRing(ItemKey(0), Layer.IN_1))
        assertFalse(joined.hasRing(ItemKey(0), Layer.IN_2))
    }
}
