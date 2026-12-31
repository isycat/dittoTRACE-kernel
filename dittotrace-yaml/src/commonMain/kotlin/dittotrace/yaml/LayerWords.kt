package dittotrace.yaml

import dittotrace.model.Layer

/** The words for layers in dittoTRACE's own files. */
object LayerWords {
    private const val INNER = "inner"
    private const val USER = "user"

    /** The word for [Layer.UNDEFINED]. */
    private const val NONE = "none"

    private val FIXED = mapOf(
        Layer.FRONT_COPPER to "front",
        Layer.BACK_COPPER to "back",
        Layer.FRONT_MASK to "front-mask",
        Layer.BACK_MASK to "back-mask",
        Layer.FRONT_SILK to "front-silk",
        Layer.BACK_SILK to "back-silk",
        Layer.FRONT_ADHESIVE to "front-glue",
        Layer.BACK_ADHESIVE to "back-glue",
        Layer.FRONT_PASTE to "front-paste",
        Layer.BACK_PASTE to "back-paste",
        Layer.FRONT_COURTYARD to "front-courtyard",
        Layer.BACK_COURTYARD to "back-courtyard",
        Layer.FRONT_FABRICATION to "front-fab",
        Layer.BACK_FABRICATION to "back-fab",
        Layer.EDGE_CUTS to "edge",
        Layer.MARGIN to "margin",
        Layer.DRAWINGS to "drawings",
        Layer.COMMENTS to "comments",
        Layer.ECO_1 to "eco1",
        Layer.ECO_2 to "eco2",
        Layer.RESCUE to "rescue",
    )

    private val words = Array(Layer.COUNT) { id ->
        val layer = Layer(id)
        when {
            layer.isInnerCopper -> INNER + layer.copperOrdinal
            layer.isUserDefined -> USER + (layer.id - Layer.RESCUE.id) / 2
            else -> FIXED[layer].orEmpty()
        }
    }

    private val byWord = words.indices.filter { words[it].isNotEmpty() }.associate { words[it] to Layer(it) } + (NONE to Layer.UNDEFINED)

    fun of(layer: Layer): String = if (layer == Layer.UNDEFINED) NONE else words[layer.id]

    fun find(word: String): Layer? = byWord[word]

    /** All of them. */
    val all: Collection<String> get() = byWord.keys
}
