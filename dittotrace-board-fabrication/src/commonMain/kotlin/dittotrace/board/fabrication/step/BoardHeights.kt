package dittotrace.board.fabrication.step

import dittotrace.board.Board
import dittotrace.board.StackLayer
import dittotrace.model.Layer

/** How high the layers of a board are, in millimetres from the bottom of its body, which has the copper of the inner layers in it. */
internal class BoardHeights(board: Board) {
    private val copper = HashMap<Layer, ClosedFloatingPointRange<Double>>()

    /** The body without the copper on its outsides. */
    val body: ClosedFloatingPointRange<Double>

    /** Whether the board does not say how thick it is, so that it is taken to be of the usual thickness. */
    val isGuessed: Boolean

    init {
        val stackup = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness)
        var z = 0L
        for (layer in stackup.layers.asReversed()) {
            when {
                layer.kind == StackLayer.Kind.DIELECTRIC -> z += layer.thickness

                layer.kind != StackLayer.Kind.COPPER -> continue

                layer.layer == Layer.BACK_COPPER -> copper[layer.layer] = -millimetres(layer.thickness.toLong())..0.0

                else -> {
                    copper[layer.layer] = millimetres(z)..millimetres(z + layer.thickness)
                    if (layer.layer != Layer.FRONT_COPPER) z += layer.thickness
                }
            }
        }
        isGuessed = millimetres(z) < THINNEST
        body = 0.0..if (isGuessed) USUAL else millimetres(z)
        val outer = copper[Layer.FRONT_COPPER]?.let { it.endInclusive - it.start } ?: 0.0
        copper[Layer.FRONT_COPPER] = body.endInclusive..body.endInclusive + outer
        copper.getOrPut(Layer.BACK_COPPER) { 0.0..0.0 }
    }

    fun copper(layer: Layer): ClosedFloatingPointRange<Double> = copper.getValue(layer)

    /** The outsides of the board with its copper. */
    val outside: ClosedFloatingPointRange<Double> =
        copper.getValue(Layer.BACK_COPPER).start..copper.getValue(Layer.FRONT_COPPER).endInclusive

    /** Where the mask or the print of a side is. */
    fun sheet(layer: Layer): Double {
        val gap = if (layer.isSolderMask) MASK_GAP else PRINT_GAP
        return if (layer.isBack) outside.start - gap else outside.endInclusive + gap
    }

    private fun millimetres(length: Long) = length / NANOMETRES

    private companion object {
        const val NANOMETRES = 1e6
        const val THINNEST = 0.01
        const val USUAL = 1.6
        const val MASK_GAP = 0.015
        const val PRINT_GAP = 0.04
    }
}
