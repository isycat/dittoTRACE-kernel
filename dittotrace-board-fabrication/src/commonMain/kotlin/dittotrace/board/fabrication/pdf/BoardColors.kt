package dittotrace.board.fabrication.pdf

import dittotrace.drawing.Color
import dittotrace.model.Layer

/** The colours that the layers of a board are drawn in. */
class BoardColors(
    /** Colours of layers, where they are other than KiCad's. */
    private val layers: Map<Layer, Color> = emptyMap(),
    val drawingSheet: Color = Color.ofBytes(red = 200, green = 114, blue = 171),
) {
    operator fun get(layer: Layer): Color = layers[layer] ?: usual(layer)

    private fun usual(layer: Layer): Color = when {
        layer == Layer.FRONT_COPPER -> FRONT
        layer == Layer.BACK_COPPER -> BACK
        layer.isCopper -> (layer.copperOrdinal - 1).let { if (it < INNER.size) INNER[it] else FURTHER[(it - INNER.size) % FURTHER.size] }
        layer.isUserDefined -> USER[(layer.id - Layer.USER_1.id) / 2 % USER.size]
        else -> OTHERS[layer] ?: USER.first()
    }

    private companion object {
        fun color(hex: String) = checkNotNull(Color.parse(hex))

        fun colors(list: String) = list.split(' ').map { color("#$it") }

        val FRONT = color("#C83434")
        val BACK = color("#4D7FC4")
        val INNER = colors("7FC87F CE7D2C 4FCBCB DB628B A7A5C6 28CCD9 E8B2A7 F2EDA1 8DCB81 ED7C33 5BC3EB F76F8E")
        val FURTHER = colors("A7A5C6 28CCD9 E8B2A7 F2EDA1 ED7C33 5BC3EB F76F8E")
        val USER = colors("C2C2C2 5994DC B4DBD2 D8C852")
        val OTHERS = mapOf(
            Layer.FRONT_ADHESIVE to "#840084",
            Layer.BACK_ADHESIVE to "#000084",
            Layer.FRONT_PASTE to "#B4A09AE6",
            Layer.BACK_PASTE to "#00C2C2E6",
            Layer.FRONT_SILK to "#F2EDA1",
            Layer.BACK_SILK to "#E8B2A7",
            Layer.FRONT_MASK to "#D864FF66",
            Layer.BACK_MASK to "#02FFEE66",
            Layer.DRAWINGS to "#C2C2C2",
            Layer.COMMENTS to "#5994DC",
            Layer.ECO_1 to "#B4DBD2",
            Layer.ECO_2 to "#D8C852",
            Layer.EDGE_CUTS to "#D0D2CD",
            Layer.MARGIN to "#FF26E2",
            Layer.FRONT_COURTYARD to "#FF26E2",
            Layer.BACK_COURTYARD to "#26E9FF",
            Layer.FRONT_FABRICATION to "#AFAFAF",
            Layer.BACK_FABRICATION to "#585D84",
        ).mapValues { color(it.value) }
    }
}
