package dittotrace.board

import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.copperStack

/** How a dielectric changes with the frequency. */
enum class DielectricModel { CONSTANT, DJORDJEVIC_SARKAR }

/** One sheet of a layer of the stack. A dielectric can be made of several. */
data class StackSheet(
    val thickness: Int = 0,
    val material: String = "",
    val color: String = "",
    val isThicknessLocked: Boolean = false,
    val epsilon: Double = 1.0,
    val lossTangent: Double = 0.0,
    /** The frequency in hertz that the two are given for. */
    val frequency: Double = 0.0,
    val model: DielectricModel = DielectricModel.CONSTANT,
)

/** A layer of what a board is made of. */
data class StackLayer(
    val kind: Kind,
    /** What users call the kind of layer. */
    val typeName: String,
    val sheets: List<StackSheet>,
    /** The layer of the board this is, where it is one. */
    val layer: Layer = Layer.UNDEFINED,
    /** Counts the dielectrics from the top. */
    val dielectric: Int = 1,
) {
    enum class Kind { COPPER, DIELECTRIC, SOLDER_PASTE, SOLDER_MASK, SILKSCREEN }

    val hasThickness: Boolean get() = kind == Kind.COPPER || kind == Kind.DIELECTRIC || kind == Kind.SOLDER_MASK
    val hasColor: Boolean get() = kind == Kind.DIELECTRIC || kind == Kind.SOLDER_MASK || kind == Kind.SILKSCREEN
    val hasEpsilon: Boolean get() = kind == Kind.DIELECTRIC || kind == Kind.SOLDER_MASK
    val hasMaterial: Boolean get() = hasColor
    val hasLossTangent: Boolean get() = hasEpsilon
    val hasFrequency: Boolean get() = kind == Kind.DIELECTRIC

    val thickness: Int get() = sheets.sumOf { it.thickness }

    companion object {
        const val COPPER_THICKNESS: Int = 35_000
        const val MASK_THICKNESS: Int = 10_000
        const val NOT_SPECIFIED: String = "Not specified"

        /** What a sheet of [kind] is where nothing is said about it. */
        fun usualSheet(kind: Kind): StackSheet = when (kind) {
            Kind.COPPER -> StackSheet(COPPER_THICKNESS)
            Kind.SOLDER_PASTE -> StackSheet()
            Kind.SOLDER_MASK -> StackSheet(MASK_THICKNESS, NOT_SPECIFIED, NOT_SPECIFIED, epsilon = 3.3)
            Kind.SILKSCREEN -> StackSheet(0, NOT_SPECIFIED, NOT_SPECIFIED, epsilon = 1.0)
            Kind.DIELECTRIC -> StackSheet(0, "FR4", NOT_SPECIFIED, epsilon = 4.5, lossTangent = 0.02, frequency = 1e9)
        }

        /** What a stack has as [layer], where a layer that is not one of the board is a dielectric; null where it is never in a stack. */
        fun kindOf(layer: Layer): Kind? = when (layer) {
            Layer.FRONT_SILK, Layer.BACK_SILK -> Kind.SILKSCREEN
            Layer.FRONT_MASK, Layer.BACK_MASK -> Kind.SOLDER_MASK
            Layer.FRONT_PASTE, Layer.BACK_PASTE -> Kind.SOLDER_PASTE
            Layer.UNDEFINED -> Kind.DIELECTRIC
            else -> if (layer.isCopper) Kind.COPPER else null
        }

        fun of(kind: Kind, typeName: String, layer: Layer = Layer.UNDEFINED): StackLayer =
            StackLayer(kind, typeName, listOf(usualSheet(kind)), layer)
    }
}

/** What a board is made of, from the top down. */
data class Stackup(
    val layers: List<StackLayer>,
    val finish: String = "None",
    /** Whether the board has to keep the properties of its dielectrics. */
    val hasDielectricConstraints: Boolean = false,
    val edgeConnector: EdgeConnector = EdgeConnector.NONE,
    val hasEdgePlating: Boolean = false,
) {
    enum class EdgeConnector { NONE, PLAIN, BEVELLED }

    val thickness: Int get() = layers.sumOf { if (it.hasThickness) it.thickness else 0 }

    /** The way from the middle of one copper layer to that of another; from the outside of an outer one. */
    fun distance(from: Layer, to: Layer): Int {
        val first = layers.indexOfFirst { it.layer == from }
        val last = layers.indexOfFirst { it.layer == to }
        if (first == last || first < 0 || last < 0) return 0
        return (minOf(first, last)..maxOf(first, last)).sumOf {
            val layer = layers[it]
            when (layer.kind) {
                StackLayer.Kind.COPPER -> if (it == first || it == last) endThickness(layer) else layer.thickness
                StackLayer.Kind.DIELECTRIC -> layer.thickness
                else -> 0
            }
        }
    }

    /** How deep a drill goes from the outside on the side of [first] to be sure to go through [last]: halfway into what is after that. */
    fun drillDepth(first: Layer, last: Layer): Int {
        val solid = layers.filter { it.kind == StackLayer.Kind.COPPER || it.kind == StackLayer.Kind.DIELECTRIC }
        val way = if (last.isBelow(first)) solid else solid.reversed()
        val end = way.indexOfFirst { it.layer == last }
        if (end < 0) return way.sumOf { it.thickness }
        return way.take(end + 1).sumOf { it.thickness } + (way.getOrNull(end + 1)?.sheets?.sumOf { it.thickness / 2 } ?: 0)
    }

    /** This stack for a board [thickness] thick with [enabled] layers: what it lacks is as usual, and what it has too much is gone. */
    fun fittedTo(enabled: LayerSet, thickness: Int): Stackup = copy(
        layers = usual(enabled, thickness).layers.map { wanted ->
            layers.find { it.layer == wanted.layer && (it.layer != Layer.UNDEFINED || it.dielectric == wanted.dielectric) } ?: wanted
        },
    )

    private fun endThickness(layer: StackLayer) = if (layer.layer.isOuterCopper) layer.thickness else layer.thickness / 2

    companion object {
        /** The stack of a board [thickness] thick with [enabled] layers, its dielectrics all as thick. */
        fun usual(enabled: LayerSet, thickness: Int = 1_600_000): Stackup {
            val copper = enabled.copperStack()
            val masks = (enabled and (LayerSet.of(Layer.FRONT_MASK) + Layer.BACK_MASK)).size
            val left = thickness - StackLayer.COPPER_THICKNESS * copper.size - StackLayer.MASK_THICKNESS * masks
            val sheet = StackLayer.usualSheet(StackLayer.Kind.DIELECTRIC).copy(thickness = left / maxOf(1, copper.size - 1))
            return Stackup(
                buildList {
                    fun add(layer: Layer, kind: StackLayer.Kind, name: String) {
                        if (layer in enabled) add(StackLayer.of(kind, name, layer))
                    }
                    add(Layer.FRONT_SILK, StackLayer.Kind.SILKSCREEN, "Top Silk Screen")
                    add(Layer.FRONT_PASTE, StackLayer.Kind.SOLDER_PASTE, "Top Solder Paste")
                    add(Layer.FRONT_MASK, StackLayer.Kind.SOLDER_MASK, "Top Solder Mask")
                    copper.forEachIndexed { i, layer ->
                        if (i > 0) {
                            val name = if (i % 2 == 1) "core" else "prepreg"
                            add(StackLayer(StackLayer.Kind.DIELECTRIC, name, listOf(sheet), dielectric = i))
                        }
                        add(layer, StackLayer.Kind.COPPER, "copper")
                    }
                    add(Layer.BACK_MASK, StackLayer.Kind.SOLDER_MASK, "Bottom Solder Mask")
                    add(Layer.BACK_PASTE, StackLayer.Kind.SOLDER_PASTE, "Bottom Solder Paste")
                    add(Layer.BACK_SILK, StackLayer.Kind.SILKSCREEN, "Bottom Silk Screen")
                },
            )
        }
    }
}
