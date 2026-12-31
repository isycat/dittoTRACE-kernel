package dittotrace.board

import dittotrace.board.ViaDraft.Field
import dittotrace.board.ViaDraft.Hole
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals

private const val UM = 1000

class ViaDraftTest {
    private val hole = Hole(400 * UM, Layer.FRONT_COPPER, Layer.BACK_COPPER)
    private val good = ViaDraft(800 * UM, hole)
    private val wider = Hole(500 * UM)

    private fun ViaDraft.field(copperLayers: Int? = null) = fault(copperLayers)?.field

    @Test
    fun sizesHaveToFit() {
        assertEquals(null, good.field(2))
        assertEquals(null, ViaDraft().field())
        assertEquals(Field.HOLE, good.copy(width = 400 * UM).field())
        assertEquals(Field.HOLE, good.copy(width = 300 * UM).field())
        assertEquals(Field.WIDTH, good.copy(width = 1).field())
        assertEquals(Field.HOLE, good.copy(hole = hole.copy(size = 1)).field())
        assertEquals(Field.HOLE, good.copy(hole = hole.copy(size = null)).field())
        assertEquals(Field.WIDTH, good.copy(width = null).field())
    }

    @Test
    fun layersHaveToBeCopperOfTheBoard() {
        assertEquals(Field.FIRST, good.copy(hole = hole.copy(last = Layer.FRONT_COPPER)).field())
        assertEquals(Field.LAST, good.copy(hole = hole.copy(last = Layer.FRONT_SILK)).field())
        assertEquals(Field.LAST, good.copy(hole = hole.copy(last = Layer.inner(2))).field(2))
        assertEquals(null, good.copy(hole = hole.copy(last = Layer.inner(2))).field(4))
    }

    @Test
    fun widerHolesHaveToFit() {
        val onFront = wider.copy(first = Layer.FRONT_COPPER, last = Layer.FRONT_SILK)
        assertEquals(null, good.copy(secondHole = wider, thirdHole = wider).field())
        assertEquals(Field.SECOND_HOLE, good.copy(secondHole = Hole(300 * UM)).field())
        assertEquals(Field.THIRD_HOLE, good.copy(thirdHole = Hole(300 * UM)).field())
        assertEquals(Field.SECOND_FIRST, good.copy(secondHole = wider.copy(first = Layer.FRONT_SILK)).field())
        assertEquals(Field.SECOND_LAST, good.copy(secondHole = onFront).field())
        assertEquals(Field.THIRD_FIRST, good.copy(thirdHole = wider.copy(first = Layer.FRONT_SILK)).field())
        assertEquals(Field.THIRD_LAST, good.copy(thirdHole = onFront).field())
    }
}
