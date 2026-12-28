package dittotrace.model

private const val HEX = 16
private const val HEX_GROUP = 8

internal val FRONT_ORDER = listOf(35, 5, 13, 9, 1, 31).map(::Layer)
internal val BACK_ORDER = listOf(29, 3, 11, 15, 7, 33).map(::Layer)
internal val TOP_ORDER = listOf(25, 27, 17, 19, 21, 23).map(::Layer)
private val DISPLAY_ORDER = listOf(9, 11, 13, 15, 5, 7, 1, 3, 17, 19, 21, 23, 25, 27, 31, 29, 35, 33).map(::Layer)
private val PLOT_BACK_ORDER = listOf(2, 3, 15, 7, 11, 29, 33).map(::Layer)
private val PLOT_FRONT_ORDER = listOf(1, 13, 5, 9, 31, 35).map(::Layer)
private val PLOT_USER_ORDER = listOf(17, 19, 21, 23).map(::Layer)

private fun LayerSet.userDefined() = (this and LayerSet.USER_DEFINED).toList()

private fun LayerSet.inOrder(order: List<Layer>) = order.filter { it in this }

/** The copper layers from the front to the back. */
fun LayerSet.copperStack(): List<Layer> = buildList {
    val inner = low and LayerSet.INNER_COPPER.low
    if (Layer.FRONT_COPPER in this@copperStack) add(Layer.FRONT_COPPER)
    var left = inner
    while (left != 0L) {
        add(Layer(left.countTrailingZeroBits()))
        left = left and left - 1
    }
    if (Layer.BACK_COPPER in this@copperStack) add(Layer.BACK_COPPER)
}

/** The layers as a list of layers shows them: copper, then the layers of both sides in pairs, then the user's. */
fun LayerSet.displayOrder(): List<Layer> = copperStack() + inOrder(DISPLAY_ORDER) + userDefined()

/** The layers from the top of the stack to its bottom, with [selected] ahead of them all. */
fun LayerSet.topToBottom(selected: Layer = Layer.UNDEFINED): List<Layer> {
    val order = inOrder(TOP_ORDER) + userDefined() + inOrder(FRONT_ORDER) + copperStack() + inOrder(BACK_ORDER)
    return if (selected in order) listOf(selected) + (order - selected) else order
}

/** The layers a board is made of from the front to the back, then all others. */
fun LayerSet.stackOrder(): List<Layer> {
    val order = inOrder(FRONT_ORDER) + copperStack() + inOrder(BACK_ORDER) + inOrder(TOP_ORDER) + userDefined()
    return if (order.size == size) order else order + (this - LayerSet.of(order))
}

/** The layers in the order they are plotted, one over the last. */
fun LayerSet.plotOrder(): List<Layer> =
    inOrder(PLOT_BACK_ORDER) + (copperStack() - Layer.BACK_COPPER).reversed() + inOrder(PLOT_FRONT_ORDER) +
        inOrder(PLOT_USER_ORDER) + userDefined().reversed() + inOrder(listOf(Layer.MARGIN, Layer.EDGE_CUTS))

/** The set after a board of [copperLayers] is turned over. */
fun LayerSet.flipped(copperLayers: Int = 0): LayerSet {
    if (!intersects(LayerSet.SIDED) && !intersects(LayerSet.INNER_COPPER)) return this
    return fold(LayerSet.NONE) { set, layer -> set + layer.flipped(copperLayers) }
}

/** The one layer of the set; null where it has none or several. */
fun LayerSet.single(): Layer? = if (size == 1) first() else null

/** The set as KiCad's files hold a mask of layers: 32 hexadecimal digits in groups of eight. */
fun LayerSet.toHex(): String = (high.toULong().toString(HEX).padStart(HEX, '0') + low.toULong().toString(HEX).padStart(HEX, '0'))
    .chunked(HEX_GROUP).joinToString("_")

fun LayerSet.containsAll(other: LayerSet): Boolean = (other - this).isEmpty()
