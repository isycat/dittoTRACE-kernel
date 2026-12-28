package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.Via
import dittotrace.model.Command
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Outcome
import dittotrace.model.copperStack

/** What is between two copper layers, and what users call it, as `core` or `prepreg`. */
data class StackDielectric(val typeName: String, val sheets: List<StackSheet>)

/**
 * The copper layers of a board, what is between them and how thick all is, from the front to the back. Colours, the finish and what else a
 * board says of its stack are not among them.
 */
data class StackSettings(
    /** How thick each copper layer is. */
    val copper: List<Int>,
    val dielectrics: List<StackDielectric>,
    val frontMask: Int = StackLayer.MASK_THICKNESS,
    val backMask: Int = StackLayer.MASK_THICKNESS,
) {
    init {
        require(copper.size in 1..Layer.MAX_COPPER && dielectrics.size == copper.size - 1) {
            "A dielectric has to be between each two copper layers"
        }
    }

    /** The layers that a board with this stack has of [layers]. */
    private fun enabledOf(layers: BoardLayers): LayerSet = (layers.enabled - LayerSet.ALL_COPPER) or LayerSet.copper(copper.size)

    /** The layers of [board] that go where it gets this stack, from the front to the back. */
    fun layersLost(board: Board): List<Layer> = (board.layers.enabled - enabledOf(board.layers)).copperStack()

    /** [board] with this stack, and with all that is on it, even on layers that it does not have then. */
    internal fun on(board: Board): Board {
        val enabled = enabledOf(board.layers)
        val own = board.stackup.layers.filter { it.layer != Layer.UNDEFINED }.associateBy { it.layer }
        var ordinal = 0
        val layers = Stackup.usual(enabled, board.setup.thickness).layers.map { usual ->
            when (usual.kind) {
                StackLayer.Kind.COPPER -> usual.copy(sheets = listOf(StackSheet(copper[ordinal++])))
                StackLayer.Kind.DIELECTRIC -> dielectrics[usual.dielectric - 1].let {
                    usual.copy(typeName = it.typeName, sheets = it.sheets)
                }
                StackLayer.Kind.SOLDER_MASK -> (own[usual.layer] ?: usual).withThickness(
                    if (usual.layer ==
                        Layer.FRONT_MASK
                    ) {
                        frontMask
                    } else {
                        backMask
                    },
                )
                else -> own[usual.layer] ?: usual
            }
        }
        val stackup = board.stackup.copy(layers = layers)
        val left = board.layers.run {
            copy(
                enabled = enabled,
                names = names.filterKeys { it in enabled },
                uses = uses.filterKeys {
                    it in
                        enabled
                },
            )
        }
        return board.copy(layers = left, setup = board.setup.copy(stackup = stackup, thickness = stackup.thickness))
    }

    private fun StackLayer.withThickness(thickness: Int): StackLayer {
        val sheet = sheets.firstOrNull() ?: StackLayer.usualSheet(kind)
        return copy(sheets = listOf(sheet.copy(thickness = thickness)))
    }

    companion object {
        /** The stack that [board] has now. It is another than that of the preset it came from once somebody has changed it. */
        fun of(board: Board): StackSettings {
            val layers = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness).layers
            fun mask(layer: Layer) = layers.find { it.layer == layer }?.thickness ?: StackLayer.MASK_THICKNESS
            return StackSettings(
                layers.filter { it.kind == StackLayer.Kind.COPPER }.map { it.thickness },
                layers.filter { it.kind == StackLayer.Kind.DIELECTRIC }.map { StackDielectric(it.typeName, it.sheets) },
                mask(Layer.FRONT_MASK),
                mask(Layer.BACK_MASK),
            )
        }
    }
}

/** What a board loses with the [layers] that go: the handles of items that go as a whole, and of those that stay on other layers. */
data class LayerLoss(val layers: List<Layer>, val whole: Set<Int>, val partly: Set<Int>) {
    val isEmpty: Boolean get() = whole.isEmpty() && partly.isEmpty()
}

/** What this board loses where it gets the stack [settings]. Holes through the whole board and footprints stay as they are. */
fun Board.lossWith(settings: StackSettings): LayerLoss {
    val layers = settings.layersLost(this)
    val whole = LinkedHashSet<Int>()
    val partly = LinkedHashSet<Int>()
    if (layers.isNotEmpty()) {
        items.forEach { handle, item ->
            val left = layers.fold<_, BoardItem?>(item) { left, layer -> left?.without(layer) }
            // A via that goes through a layer but does not end there loses nothing that anybody sees.
            if (left == null) {
                whole += handle
            } else if (left != item && item !is Via) {
                partly += handle
            }
        }
    }
    return LayerLoss(layers, whole, partly)
}

/**
 * Gives a board the stack [settings], with as many copper layers as that has. Where something is on a layer that goes, it is refused with
 * the handles of that, unless it is said that this is to go too.
 */
data class ChangeStack(val settings: StackSettings, val removesItems: Boolean = false) : Command<Board> {
    override val name get() = "Change Layer Stack"

    override fun applyTo(design: Board): Outcome<Board> {
        if (StackSettings.of(design) == settings) return Outcome.Done(design)
        val loss = design.lossWith(settings)
        if (!loss.isEmpty &&
            !removesItems
        ) {
            return Outcome.Refused("Something is on the layers that go", (loss.whole + loss.partly).sorted())
        }
        val cleared = loss.layers.fold(design.withoutAll(loss.whole)) { board, layer -> board.withoutItemsOn(layer) }
        return design.orSame(settings.on(cleared))
    }
}
