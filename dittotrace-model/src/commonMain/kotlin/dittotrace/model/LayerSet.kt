package dittotrace.model

/** The set of this layer and [other]. */
operator fun Layer.plus(other: Layer): LayerSet = LayerSet.of(this) + other

/** A set of board layers, one bit each. */
class LayerSet private constructor(internal val low: Long, internal val high: Long) : Iterable<Layer> {
    val size: Int get() = low.countOneBits() + high.countOneBits()

    fun isEmpty(): Boolean = low or high == 0L

    fun isNotEmpty(): Boolean = !isEmpty()

    operator fun contains(layer: Layer): Boolean {
        if (!layer.isOnBoard) return false
        return (if (layer.id < WORD) low else high) ushr layer.id and 1L != 0L
    }

    fun intersects(other: LayerSet): Boolean = low and other.low or (high and other.high) != 0L

    operator fun plus(layer: Layer): LayerSet = when {
        !layer.isOnBoard -> this
        layer.id < WORD -> of(low or (1L shl layer.id), high)
        else -> of(low, high or (1L shl layer.id))
    }

    operator fun minus(layer: Layer): LayerSet = when {
        !layer.isOnBoard -> this
        layer.id < WORD -> of(low and (1L shl layer.id).inv(), high)
        else -> of(low, high and (1L shl layer.id).inv())
    }

    infix fun or(other: LayerSet): LayerSet = of(low or other.low, high or other.high)

    infix fun and(other: LayerSet): LayerSet = of(low and other.low, high and other.high)

    operator fun minus(other: LayerSet): LayerSet = of(low and other.low.inv(), high and other.high.inv())

    private fun of(low: Long, high: Long) = if (low == this.low && high == this.high) this else LayerSet(low, high)

    /** The layers by number: copper is not together. */
    override fun iterator(): Iterator<Layer> = object : Iterator<Layer> {
        private var lowLeft = low
        private var highLeft = high

        override fun hasNext() = lowLeft or highLeft != 0L

        override fun next(): Layer {
            if (lowLeft != 0L) return Layer(lowLeft.countTrailingZeroBits()).also { lowLeft = lowLeft and lowLeft - 1 }
            if (highLeft == 0L) throw NoSuchElementException()
            return Layer(WORD + highLeft.countTrailingZeroBits()).also { highLeft = highLeft and highLeft - 1 }
        }
    }

    val copper: LayerSet get() = this and ALL_COPPER
    val nonCopper: LayerSet get() = this - ALL_COPPER

    override fun equals(other: Any?): Boolean = other is LayerSet && other.low == low && other.high == high

    override fun hashCode(): Int = low.hashCode() * HASH_FACTOR + high.hashCode()

    override fun toString(): String = joinToString(" ", "[", "]")

    companion object {
        private const val WORD = 64
        private const val HASH_FACTOR = 31
        private const val EVEN_BITS = 0x5555555555555555L

        val NONE: LayerSet = LayerSet(0, 0)
        val ALL: LayerSet = LayerSet(-1, EVEN_BITS.inv())

        fun of(layers: Iterable<Layer>): LayerSet = layers.fold(NONE) { set, layer -> set + layer }

        fun of(layer: Layer): LayerSet = NONE + layer

        private fun ofNumbers(vararg layers: Int) = of(layers.map(::Layer))

        val ALL_COPPER: LayerSet = LayerSet(EVEN_BITS, 0)
        val OUTER_COPPER: LayerSet = ofNumbers(0, 2)
        val INNER_COPPER: LayerSet = ALL_COPPER - OUTER_COPPER

        /** The copper layers of a board that has [count] of them. */
        fun copper(count: Int): LayerSet = of((1..count - 2).map(Layer::inner)) or if (count > 1) OUTER_COPPER else of(Layer.FRONT_COPPER)

        /** The layers of one side that are neither copper nor the user's. */
        val FRONT_TECHNICAL: LayerSet = of(FRONT_ORDER)
        val BACK_TECHNICAL: LayerSet = of(BACK_ORDER)
        val TECHNICAL: LayerSet = FRONT_TECHNICAL or BACK_TECHNICAL
        val SILK: LayerSet = Layer.FRONT_SILK + Layer.BACK_SILK
        val FRONT: LayerSet = FRONT_TECHNICAL + Layer.FRONT_COPPER
        val BACK: LayerSet = BACK_TECHNICAL + Layer.BACK_COPPER
        val SIDED: LayerSet = FRONT or BACK

        /** Silkscreen, mask, adhesive and paste, which are made on the board. */
        val FRONT_BOARD_TECHNICAL: LayerSet = ofNumbers(1, 5, 9, 13)
        val BACK_BOARD_TECHNICAL: LayerSet = ofNumbers(3, 7, 11, 15)
        val BOARD_TECHNICAL: LayerSet = FRONT_BOARD_TECHNICAL or BACK_BOARD_TECHNICAL
        val PHYSICAL: LayerSet = BOARD_TECHNICAL or ALL_COPPER

        val FRONT_ASSEMBLY: LayerSet = ofNumbers(5, 1, 35, 31)
        val BACK_ASSEMBLY: LayerSet = ofNumbers(7, 3, 33, 29)
        val USER: LayerSet = of(TOP_ORDER)
        val USER_DEFINED: LayerSet = userDefined(Layer.MAX_USER_DEFINED)

        /** User.1 to User.[count]. */
        fun userDefined(count: Int): LayerSet = of((1..count).map(Layer::user))
    }
}

/**
 * How many copper layers there are from [start] to [end], both counted, on a board with [copperLayers] of them, given
 * from the front down.
 */
fun copperLayersBetween(start: Layer, end: Layer, copperLayers: Int): Int {
    val top = if (start == Layer.BACK_COPPER) end else start
    val bottom = if (start == Layer.BACK_COPPER) start else end
    val last = if (bottom == Layer.BACK_COPPER) copperLayers - 1 else bottom.copperOrdinal
    return last - top.copperOrdinal + 1
}

/** Whether copper [layer] lies in the stack from [start] to [end], given in either order. */
fun isBetween(start: Layer, end: Layer, layer: Layer): Boolean =
    layer.isCopper && layer.copperOrdinal in minOf(start.copperOrdinal, end.copperOrdinal)..maxOf(start.copperOrdinal, end.copperOrdinal)
