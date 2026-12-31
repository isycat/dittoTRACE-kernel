package dittotrace.model

/** The set of this layer and [other]. */
operator fun Layer.plus(other: Layer): LayerSet = LayerSet.of(this) + other

/** A set of board layers, one bit each. */
class LayerSet private constructor(private val low: Long, private val high: Long) : Iterable<Layer> {
    val size: Int get() = low.countOneBits() + high.countOneBits()

    fun isEmpty(): Boolean = low or high == 0L

    fun isNotEmpty(): Boolean = !isEmpty()

    operator fun contains(layer: Layer): Boolean {
        if (!layer.isOnBoard) return false
        return (if (layer.id < WORD) low else high) ushr layer.id and 1L != 0L
    }

    fun containsAll(other: LayerSet): Boolean = other.low and low.inv() == 0L && other.high and high.inv() == 0L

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

    /** The copper layers from the front to the back. */
    fun copperStack(): List<Layer> = buildList {
        val inner = low and INNER_COPPER.low
        if (Layer.FRONT_COPPER in this@LayerSet) add(Layer.FRONT_COPPER)
        var left = inner
        while (left != 0L) {
            add(Layer(left.countTrailingZeroBits()))
            left = left and left - 1
        }
        if (Layer.BACK_COPPER in this@LayerSet) add(Layer.BACK_COPPER)
    }

    private fun userDefined() = (this and USER_DEFINED).toList()

    private fun inOrder(order: List<Layer>) = order.filter { it in this }

    /** The layers as a list of layers shows them: copper, then the layers of both sides in pairs, then the user's. */
    fun displayOrder(): List<Layer> = copperStack() + inOrder(DISPLAY_ORDER) + userDefined()

    /** The layers from the top of the stack to its bottom, with [selected] ahead of them all. */
    fun topToBottom(selected: Layer = Layer.UNDEFINED): List<Layer> {
        val order = inOrder(TOP_ORDER) + userDefined() + inOrder(FRONT_ORDER) + copperStack() + inOrder(BACK_ORDER)
        return if (selected in order) listOf(selected) + (order - selected) else order
    }

    /** The layers in the order they are plotted, one over the last. */
    fun plotOrder(): List<Layer> = inOrder(PLOT_BACK_ORDER) + (copperStack() - Layer.BACK_COPPER).reversed() + inOrder(PLOT_FRONT_ORDER) +
        inOrder(PLOT_USER_ORDER) + userDefined().reversed() + inOrder(listOf(Layer.MARGIN, Layer.EDGE_CUTS))

    /** The set after a board of [copperLayers] is turned over. */
    fun flipped(copperLayers: Int = 0): LayerSet {
        if (!intersects(SIDED) && !intersects(INNER_COPPER)) return this
        return fold(NONE) { set, layer -> set + layer.flipped(copperLayers) }
    }

    /** The one layer of the set; null where it has none or several. */
    fun single(): Layer? = if (size == 1) first() else null

    override fun equals(other: Any?): Boolean = other is LayerSet && other.low == low && other.high == high

    override fun hashCode(): Int = low.hashCode() * HASH_FACTOR + high.hashCode()

    override fun toString(): String = joinToString(" ", "[", "]")

    /** The set as KiCad's files hold a mask of layers: 32 hexadecimal digits in groups of eight. */
    fun toHex(): String = (high.toULong().toString(HEX).padStart(HEX, '0') + low.toULong().toString(HEX).padStart(HEX, '0'))
        .chunked(HEX_GROUP).joinToString("_")

    companion object {
        private const val WORD = 64
        private const val HASH_FACTOR = 31
        private const val HEX = 16
        private const val HEX_GROUP = 8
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

        private val FRONT_ORDER = listOf(35, 5, 13, 9, 1, 31).map(::Layer)
        private val BACK_ORDER = listOf(29, 3, 11, 15, 7, 33).map(::Layer)
        private val TOP_ORDER = listOf(25, 27, 17, 19, 21, 23).map(::Layer)
        private val DISPLAY_ORDER = listOf(9, 11, 13, 15, 5, 7, 1, 3, 17, 19, 21, 23, 25, 27, 31, 29, 35, 33).map(::Layer)
        private val PLOT_BACK_ORDER = listOf(2, 3, 15, 7, 11, 29, 33).map(::Layer)
        private val PLOT_FRONT_ORDER = listOf(1, 13, 5, 9, 31, 35).map(::Layer)
        private val PLOT_USER_ORDER = listOf(17, 19, 21, 23).map(::Layer)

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
