package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompoundShapeTest {
    private val shapesA = listOf(Disc(Point(0, 0), 100), Disc(Point(80, 0), 100))
    private val shapesB = listOf(Disc(Point(0, 80), 100), Disc(Point(80, 80), 100))
    private val shapesC = listOf(Disc(Point(0, 280), 100), Disc(Point(80, 280), 100))
    private val compoundA = CompoundShape(shapesA)
    private val compoundB = CompoundShape(shapesB)
    private val compoundC = CompoundShape(shapesC)

    @Test
    fun shapeCompoundCollide() {
        val contact = Contact()
        assertTrue(compoundA.collides(compoundB, 0, contact))
        assertEquals(0, contact.distance)
        assertFalse(compoundA.collides(compoundC, 0, contact))
        assertEquals(0, contact.distance)
        assertTrue(compoundA.collides(compoundC, 100, contact))
        assertEquals(80, contact.distance)
        assertTrue(shapesA[0].collides(compoundB, 0))
        assertTrue(shapesA[1].collides(compoundB, 0))
        assertTrue(compoundB.collides(shapesA[0], 0))
        assertTrue(compoundB.collides(shapesA[1], 0))
        assertTrue(shapesB[0].collides(compoundA, 0))
        assertTrue(shapesB[1].collides(compoundA, 0))
        assertTrue(compoundA.collides(shapesB[0], 0))
        assertTrue(compoundA.collides(shapesB[1], 0))
        assertFalse(shapesC[0].collides(compoundA, 0))
        assertFalse(shapesC[1].collides(compoundA, 0))
        assertFalse(compoundA.collides(shapesC[0], 0))
        assertFalse(compoundA.collides(shapesC[1], 0))
        assertFalse(shapesA[0].collides(compoundC, 0))
        assertFalse(shapesA[1].collides(compoundC, 0))
        assertFalse(compoundC.collides(shapesA[0], 0))
        assertFalse(compoundC.collides(shapesA[1], 0))
        assertTrue(shapesC[0].collides(compoundA, 100, contact))
        assertEquals(80, contact.distance)
        assertTrue(shapesC[1].collides(compoundA, 100, contact))
        assertEquals(80, contact.distance)
        assertTrue(compoundA.collides(shapesC[0], 100, contact))
        assertEquals(80, contact.distance)
        assertTrue(compoundA.collides(shapesC[1], 100, contact))
        assertEquals(80, contact.distance)
    }
}
