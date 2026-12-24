package dittotrace.snapping

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SnapIdTest {
    private val one = Uuid(0, 1)
    private val two = Uuid(0, 2)
    private val item = SnapId(SnapId.Kind.ITEM, one, 1, 2)
    private val anchor = SnapId(SnapId.Kind.ANCHOR, two, 3, 4)

    @Test
    fun theKindCounts() {
        assertEquals(SnapId(SnapId.Kind.ITEM, one, 1, 2), item)
        assertNotEquals(item.copy(kind = SnapId.Kind.ANCHOR), item)
    }

    @Test
    fun theOrderOfCoordinatesCounts() =
        assertNotEquals(SnapId.of(SnapId.Kind.CONSTRUCTION, Point(1, 2)), SnapId.of(SnapId.Kind.CONSTRUCTION, Point(2, 1)))

    @Test
    fun aCrossingHasOneNameFromBothSides() = assertEquals(SnapId.crossing(item, anchor, 5), SnapId.crossing(anchor, item, 5))

    @Test
    fun aNameOfSeveralDoesNotDependOnTheirOrder() {
        fun together(kind: SnapId.Kind, vararg targets: Int) = SnapId.together(kind, targets.map { Uuid(0, it.toLong()) }, 3)
        assertEquals(together(SnapId.Kind.ANCHOR, 1, 2), together(SnapId.Kind.ANCHOR, 2, 1))
        assertNotEquals(Uuid.NIL, together(SnapId.Kind.ANCHOR, 1, 1).target)
        assertNotEquals(together(SnapId.Kind.ANCHOR, 1, 2).target, together(SnapId.Kind.CONSTRUCTED_ANCHOR, 1, 2).target)
    }

    @Test
    fun namesStayTheSameFromVersionToVersion() {
        fun check(expected: String, id: SnapId) = assertEquals(expected, id.target.toString().replace("-", ""))
        check("b1fa72f98d0eaaf396ce1f1030e5f274", SnapId.of(SnapId.Kind.CONSTRUCTION, Point(123, -456), 7))
        check("38ec5cc638db882f25564f708cd908d4", item.derived(SnapId.Kind.BOUNDS_X, 8, 9))
        check("b260a931293228a311feb6c704737605", SnapId.crossing(item, anchor, 5))
        check("8f02794a0e8da19751d9debf2e2eeeee", SnapId.together(SnapId.Kind.ANCHOR, listOf(two, one), 3))
    }
}
