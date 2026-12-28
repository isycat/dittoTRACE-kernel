package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.anchoredAt
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.rotated
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PartComparisonTest {
    private val shape = UsualParts.sided.getValue("SOIC-8")
    private val part = shape.footprint()

    private fun Footprint.turned() = copy(pads = pads.map { it.copy(at = it.at.rotated(Angle.QUARTER), angle = Angle.QUARTER) })

    @Test
    fun aPartFitsItsFootprintHoweverThatIsTurned() {
        assertTrue(shape.comparedWith(part).isSame)
        val moved = part.anchoredAt(Point(1_000_000, 500_000)).copy(transform = Transform())
        assertTrue(shape.comparedWith(moved).isSame)
        val turned = shape.comparedWith(part.turned())
        assertEquals(1, turned.quarters)
        assertTrue(turned.isSame)
    }

    @Test
    fun padsThatAreOffAreNamed() {
        val off = part.copy(pads = part.pads.map { if (it.number == "2") it.copy(at = it.at + Point(0, 100_000)) else it })
        val difference = shape.comparedWith(off).differences.single()
        assertEquals("2", difference.number)
        assertEquals(Point(0, 100_000), difference.off)
        assertTrue(shape.comparedWith(off, tolerance = 200_000).isSame)
    }

    @Test
    fun missingPadsAndPadsTooManyAreNamed() {
        val without = part.copy(pads = part.pads.filter { it.number != "6" } + part.pads.first().copy(number = "9"))
        val differences = shape.comparedWith(without).differences.associateBy { it.number }
        assertEquals(setOf("6", "9"), differences.keys)
        assertNull(differences.getValue("6").pad)
        assertNull(differences.getValue("9").at)
    }

    @Test
    fun aWiderPartDoesNotFit() {
        val differences = UsualParts.sided.getValue("SOIC-16W").copy(pinsAtSides = 4).comparedWith(part).differences
        assertEquals(8, differences.size)
        assertTrue(differences.all { it.off.x != 0 })
    }
}
