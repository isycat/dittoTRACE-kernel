package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NormalizeTest {
    @Test
    fun splitCoincidentOutlineOppositeDirection() {
        val set = polygonsOf(
            polylineOf(
                7600000 to 9000000, 6600000 to 9000000, 6600000 to 8750000, 7000000 to 8750000,
                7000000 to 9000000, 7250000 to 9000000, 7250000 to 8500000, 7000000 to 8500000,
                7000000 to 8750000, 6600000 to 8750000, 6600000 to 8000000, 7600000 to 8000000,
                closed = true,
            ),
        )
        set.simplify()
        assertEquals(1, set.outlineCount)
        assertEquals(10, set.outline(0).size)
        assertTrue(set.areArcsInPlace())
    }

    @Test
    fun splitCoincidentOutlineSameDirection() {
        val set = polygonsOf(
            polylineOf(
                9912310 to 8325057, 9288816 to 8948550, 8000000 to 8567586, 9428364 to 8547698, 9585009 to 8652365,
                9613140 to 8624234, 9471719 to 8482813, 9428364 to 8547698, 8000000 to 8567586,
                closed = true,
            ),
        )
        set.simplify()
        assertEquals(1, set.outlineCount)
        assertEquals(7, set.outline(0).size)
        assertTrue(set.areArcsInPlace())
    }
}
