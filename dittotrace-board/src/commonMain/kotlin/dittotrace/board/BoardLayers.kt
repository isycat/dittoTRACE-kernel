package dittotrace.board

import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** The layers a board has, what they are for, and the names users give them. */
data class BoardLayers(
    val enabled: LayerSet = LayerSet.copper(2) or LayerSet.TECHNICAL or LayerSet.USER or LayerSet.userDefined(count = 4),
    val names: Map<Layer, String> = emptyMap(),
    val uses: Map<Layer, Use> = emptyMap(),
) {
    enum class Use {
        SIGNAL,
        POWER,

        /** For ground. KiCad knows it as a layer for power. */
        GROUND,
        MIXED,
        JUMPER,
        AUXILIARY,
        FRONT,
        BACK,
        ;

        /** Whether a layer is for copper areas, which tracks are to leave whole. */
        val isPlane: Boolean get() = this == POWER || this == GROUND
    }

    val copperCount: Int get() = enabled.copper.size

    fun name(layer: Layer): String = names[layer] ?: usualName(layer)

    fun use(layer: Layer): Use = uses[layer] ?: Use.SIGNAL

    /** The layer that users or files call [name]. */
    fun find(name: String): Layer? = names.entries.find { it.value == name }?.key
        ?: Layer.ofFileName(name).takeIf { it != Layer.UNDEFINED }
        ?: USUAL_NAMES.entries.find { it.value == name }?.key

    companion object {
        /** What a layer is called where the user gives it no name. */
        fun usualName(layer: Layer): String = USUAL_NAMES[layer] ?: layer.fileName

        private val USUAL_NAMES = mapOf(
            Layer.BACK_ADHESIVE to "B.Adhesive",
            Layer.FRONT_ADHESIVE to "F.Adhesive",
            Layer.BACK_SILK to "B.Silkscreen",
            Layer.FRONT_SILK to "F.Silkscreen",
            Layer.DRAWINGS to "User.Drawings",
            Layer.COMMENTS to "User.Comments",
            Layer.ECO_1 to "User.Eco1",
            Layer.ECO_2 to "User.Eco2",
            Layer.FRONT_COURTYARD to "F.Courtyard",
            Layer.BACK_COURTYARD to "B.Courtyard",
        )
    }
}
