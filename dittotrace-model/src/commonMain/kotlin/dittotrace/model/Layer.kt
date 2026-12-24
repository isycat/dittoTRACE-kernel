package dittotrace.model

import kotlin.jvm.JvmInline

/**
 * A layer of a board. Copper layers have even numbers and every other layer an odd one, as in KiCad, so past the last
 * copper layer even numbers are no layers.
 */
@JvmInline
value class Layer(val id: Int) : Comparable<Layer> {
    val isCopper: Boolean get() = id and 1 == 0 && id in 0 until MAX_COPPER * 2
    val isOuterCopper: Boolean get() = this == FRONT_COPPER || this == BACK_COPPER
    val isInnerCopper: Boolean get() = isCopper && !isOuterCopper
    val isOnBoard: Boolean get() = isCopper || (id and 1 == 1 && id in 0 until COUNT)
    val isSolderMask: Boolean get() = this == FRONT_MASK || this == BACK_MASK

    /** Whether the layer is one of those with no meaning of their own: drawings, comments, Eco and User.1 on. */
    val isUser: Boolean
        get() = this == DRAWINGS || this == COMMENTS || this == ECO_1 || this == ECO_2 || isUserDefined

    /** User.1 to User.45. */
    val isUserDefined: Boolean get() = id >= USER_1.id && isOnBoard && !isCopper

    val isFront: Boolean get() = this in LayerSet.FRONT
    val isBack: Boolean get() = this in LayerSet.BACK

    /** Where a copper layer stands counted from the front: 0 for the front, 31 for the back. */
    val copperOrdinal: Int
        get() = when (this) {
            FRONT_COPPER -> 0
            BACK_COPPER -> MAX_COPPER - 1
            else -> (id - BACK_COPPER.id) / 2
        }

    /** Whether this copper layer is further from the front than [other]. */
    fun isBelow(other: Layer): Boolean = when {
        this == other -> false
        this == BACK_COPPER -> true
        other == BACK_COPPER -> false
        else -> id > other.id
    }

    /** The layer this one becomes when a board of [copperLayers] is turned over; 0 leaves inner layers as they are. */
    fun flipped(copperLayers: Int = 0): Layer {
        if (this == FRONT_COPPER) return BACK_COPPER
        if (this == BACK_COPPER) return FRONT_COPPER
        if (isInnerCopper) {
            if (copperLayers < SMALLEST_INNER_STACK) return this
            return Layer((copperLayers - 2 - copperOrdinal) * 2 + IN_1.id)
        }
        val place = SIDED_PAIRS.indexOf(id)
        return if (place < 0) this else Layer(SIDED_PAIRS[place xor 1])
    }

    /** The name KiCad's files know the layer by. */
    val fileName: String
        get() = when {
            id < 0 -> "UNDEFINED"
            isUserDefined -> "User.${(id - RESCUE.id) / 2}"
            isInnerCopper -> "In$copperOrdinal.Cu"
            isCopper -> if (this == FRONT_COPPER) "F.Cu" else "B.Cu"
            else -> FILE_NAMES[id / 2]
        }

    override fun compareTo(other: Layer): Int = id.compareTo(other.id)

    override fun toString(): String = fileName

    companion object {
        const val COUNT: Int = 128
        const val MAX_COPPER: Int = 32
        const val MAX_USER_DEFINED: Int = 45
        private const val SMALLEST_INNER_STACK = 4

        val FRONT_COPPER: Layer = Layer(0)
        val BACK_COPPER: Layer = Layer(2)
        val IN_1: Layer = Layer(4)
        val IN_2: Layer = Layer(6)
        val IN_30: Layer = Layer(62)
        val FRONT_MASK: Layer = Layer(1)
        val BACK_MASK: Layer = Layer(3)
        val FRONT_SILK: Layer = Layer(5)
        val BACK_SILK: Layer = Layer(7)
        val FRONT_ADHESIVE: Layer = Layer(9)
        val BACK_ADHESIVE: Layer = Layer(11)
        val FRONT_PASTE: Layer = Layer(13)
        val BACK_PASTE: Layer = Layer(15)
        val DRAWINGS: Layer = Layer(17)
        val COMMENTS: Layer = Layer(19)
        val ECO_1: Layer = Layer(21)
        val ECO_2: Layer = Layer(23)
        val EDGE_CUTS: Layer = Layer(25)
        val MARGIN: Layer = Layer(27)
        val BACK_COURTYARD: Layer = Layer(29)
        val FRONT_COURTYARD: Layer = Layer(31)
        val BACK_FABRICATION: Layer = Layer(33)
        val FRONT_FABRICATION: Layer = Layer(35)
        val RESCUE: Layer = Layer(37)
        val USER_1: Layer = Layer(39)

        /** No layer at all. */
        val UNDEFINED: Layer = Layer(-1)

        /** Copper layer [number] between the front and the back, from 1. */
        fun inner(number: Int): Layer = Layer(BACK_COPPER.id + number * 2)

        /** Layer User.[number], from 1. */
        fun user(number: Int): Layer = Layer(RESCUE.id + number * 2)

        private val FILE_NAMES = listOf(
            "F.Mask", "B.Mask", "F.SilkS", "B.SilkS", "F.Adhes", "B.Adhes", "F.Paste", "B.Paste", "Dwgs.User", "Cmts.User", "Eco1.User",
            "Eco2.User", "Edge.Cuts", "Margin", "B.CrtYd", "F.CrtYd", "B.Fab", "F.Fab", "Rescue",
        )

        /** Layers of the two sides, each front one next to its back one. */
        private val SIDED_PAIRS = intArrayOf(1, 3, 5, 7, 9, 11, 13, 15, 30, 30, 31, 29, 35, 33)

        private val BY_NAME = (0 until COUNT).filter { Layer(it).isOnBoard }.associateBy { Layer(it).fileName }

        /** The layer KiCad's files call [name], [UNDEFINED] where there is none. */
        fun ofFileName(name: String): Layer = BY_NAME[name]?.let(::Layer) ?: UNDEFINED
    }
}

/**
 * The copper layers of a board of [copperLayers], fewer than two counting as two, from [from] to [to] in the order they lie,
 * whichever of them is above.
 */
fun layersBetween(from: Layer, to: Layer, copperLayers: Int): List<Layer> {
    require(from.isCopper && to.isCopper) { "only copper layers lie in an order" }
    val last = maxOf(copperLayers, 2) - 1

    fun depth(layer: Layer): Int = when (layer) {
        Layer.FRONT_COPPER -> 0
        Layer.BACK_COPPER -> last
        else -> (layer.id - Layer.BACK_COPPER.id) / 2
    }

    fun layer(depth: Int): Layer = when (depth) {
        0 -> Layer.FRONT_COPPER
        last -> Layer.BACK_COPPER
        else -> Layer.inner(depth)
    }
    val start = depth(from)
    val end = depth(to)
    return (if (start <= end) start..end else start downTo end).map(::layer)
}
