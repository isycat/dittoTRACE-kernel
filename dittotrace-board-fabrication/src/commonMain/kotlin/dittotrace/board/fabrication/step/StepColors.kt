package dittotrace.board.fabrication.step

import dittotrace.board.Board
import dittotrace.board.StackLayer
import dittotrace.drawing.Color
import dittotrace.model.Layer
import dittotrace.step.Paint

/** The colours of a board, by what is said of the layers it is made of. */
internal class StepColors(board: Board, private val hasMask: Boolean) {
    private val layers = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness).layers

    val body: Paint get() = if (hasMask) core() else mask(Layer.FRONT_MASK).copy(alpha = 1.0)

    /** The colour of the solder mask on [layer], darker than that by its name, as the board shines through. */
    fun mask(layer: Layer): Paint {
        val color = of(layer, MASKS, MASK_ALPHA) ?: return Paint(red = 0.08, green = 0.2, blue = 0.14, alpha = MASK_ALPHA)
        return Paint(color.red * DARKER, color.green * DARKER, color.blue * DARKER, color.alpha)
    }

    fun print(layer: Layer): Paint = of(layer, MASKS, alpha = 1.0) ?: Paint(red = 1.0, green = 1.0, blue = 1.0, alpha = PRINT_ALPHA)

    private fun core(): Paint {
        val core = layers.lastOrNull { it.kind == StackLayer.Kind.DIELECTRIC && it.typeName == CORE }
        return core?.let { color(it, CORES, alpha = 1.0) } ?: Paint(red = 0.42, green = 0.45, blue = 0.29)
    }

    private fun of(layer: Layer, names: Map<String, Int>, alpha: Double): Paint? =
        layers.find { it.layer == layer }?.let { color(it, names, alpha) }

    private fun color(layer: StackLayer, names: Map<String, Int>, alpha: Double): Paint? {
        val name = layer.sheets.first().color
        if (name.startsWith("#")) return Color.parse(name)?.run { Paint(red, green, blue, this.alpha) }
        val known = names[name] ?: return null
        fun part(place: Int) = (known shr (Byte.SIZE_BITS * place) and FULL) / FULL.toDouble()
        return Paint(part(2), part(1), part(0), alpha)
    }

    companion object {
        val COPPER: Paint = Paint(red = 0.7, green = 0.61, blue = 0.0)

        /** Pads look different from other copper where parts are shown on them. */
        val PAD: Paint = Paint(red = 0.5, green = 0.5, blue = 0.5)
        private const val FULL = 0xFF
        private const val DARKER = 0.8
        private const val MASK_ALPHA = 0.83
        private const val PRINT_ALPHA = 0.9
        private const val CORE = "core"
        private val MASKS = mapOf(
            "Green" to 0x143324,
            "Red" to 0xB51315,
            "Blue" to 0x023BA2,
            "Purple" to 0x200235,
            "Black" to 0x0B0B0B,
            "White" to 0xF5F5F5,
            "Yellow" to 0xC2C300,
            "User defined" to 0x808080,
        )
        private val CORES = mapOf(
            "FR4 natural" to 0x6D744B,
            "PTFE natural" to 0xFCFCFA,
            "Polyimide" to 0xCD8200,
            "Phenolic natural" to 0x5C1106,
            "Aluminum" to 0xD5D5D5,
            "User defined" to 0x808080,
        )
    }
}
