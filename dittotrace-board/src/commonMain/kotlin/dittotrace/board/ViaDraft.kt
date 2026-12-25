package dittotrace.board

import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** The measures of a via as they are entered, null where nothing is. */
data class ViaDraft(
    val width: Int? = null,
    val hole: Hole = Hole(),
    /** The wider holes from either side that take away the copper of the first. */
    val secondHole: Hole? = null,
    val thirdHole: Hole? = null,
) {
    data class Hole(val size: Int? = null, val first: Layer? = null, val last: Layer? = null)

    enum class Field { WIDTH, HOLE, FIRST, LAST, SECOND_HOLE, SECOND_FIRST, SECOND_LAST, THIRD_HOLE, THIRD_FIRST, THIRD_LAST }

    /** What is wrong with the value of [field]. */
    data class Fault(val field: Field, val text: String)

    /** What is wrong first, on a board with [copperLayers] of them where that is known. */
    fun fault(copperLayers: Int? = null): Fault? = sizeFault()
        ?: layerFault(hole.first, Field.FIRST, copperLayers)
        ?: layerFault(hole.last, Field.LAST, copperLayers)
        ?: Fault(Field.FIRST, "Via start layer and end layer cannot be the same").takeIf { hole.first != null && hole.first == hole.last }
        ?: holeFault(secondHole, Field.SECOND_HOLE, Field.SECOND_FIRST, Field.SECOND_LAST, copperLayers)
        ?: holeFault(thirdHole, Field.THIRD_HOLE, Field.THIRD_FIRST, Field.THIRD_LAST, copperLayers)

    private fun sizeFault(): Fault? {
        val drill = hole.size
        return when {
            width != null && width < SMALLEST -> Fault(Field.WIDTH, "Via diameter is too small.")
            drill != null && drill < SMALLEST -> Fault(Field.HOLE, "Via drill is too small.")
            width != null && drill == null -> Fault(Field.HOLE, "No via hole size defined.")
            width == null && drill != null -> Fault(Field.WIDTH, "No via diameter defined.")
            width != null && drill != null && width <= drill -> Fault(Field.HOLE, "Via hole size must be smaller than via diameter")
            else -> null
        }
    }

    private fun holeFault(wider: Hole?, size: Field, first: Field, last: Field, copperLayers: Int?): Fault? = when {
        wider?.size == null -> null
        wider.size < (hole.size ?: SMALLEST) -> Fault(size, "Backdrill diameter is too small.")
        else -> layerFault(wider.first, first, copperLayers) ?: layerFault(wider.last, last, copperLayers)
    }

    private fun layerFault(layer: Layer?, field: Field, copperLayers: Int?): Fault? = when {
        layer == null -> null
        !layer.isCopper -> Fault(field, "Via layer must be a copper layer.")
        copperLayers != null && layer !in LayerSet.copper(copperLayers) -> Fault(field, "Via layer is outside the board stack.")
        else -> null
    }

    private companion object {
        /** No measure is smaller than this. */
        const val SMALLEST = 1000
    }
}
