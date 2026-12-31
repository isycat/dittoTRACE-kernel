package dittotrace.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LayersBetweenTest {
    private val front = Layer.FRONT_COPPER
    private val back = Layer.BACK_COPPER

    private fun inner(vararg numbers: Int) = numbers.map(Layer::inner)

    @Test
    fun layersFollowEachOtherAsTheyLie() {
        assertEquals(listOf(front, back), layersBetween(front, back, 2))
        assertEquals(listOf(front) + inner(1, 2) + back, layersBetween(front, back, 4))
        assertEquals(listOf(back) + inner(2, 1) + front, layersBetween(back, front, 4))
        assertEquals(inner(1, 2, 3, 4) + back, layersBetween(inner(1).single(), back, 6))
        assertEquals(inner(3, 2, 1) + front, layersBetween(inner(3).single(), front, 6))
        assertEquals(listOf(back) + inner(2), layersBetween(back, inner(2).single(), 4))
        assertEquals(listOf(back) + inner(4, 3, 2), layersBetween(back, inner(2).single(), 6))
        assertEquals(inner(2), layersBetween(inner(2).single(), inner(2).single(), 6))
        assertEquals(32, layersBetween(front, back, 32).size)
    }

    @Test
    fun invalidLayerThrowsException() {
        assertFailsWith<IllegalArgumentException> { layersBetween(Layer.FRONT_MASK, back, 4) }
        assertFailsWith<IllegalArgumentException> { layersBetween(front, Layer.BACK_MASK, 4) }
    }

    @Test
    fun fewerThanTwoLayersCountAsTwo() {
        for (count in listOf(0, 1, -5)) assertEquals(listOf(front, back), layersBetween(front, back, count))
    }
}
