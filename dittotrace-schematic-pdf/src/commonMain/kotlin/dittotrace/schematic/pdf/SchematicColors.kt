package dittotrace.schematic.pdf

import dittotrace.drawing.Color
import dittotrace.schematic.view.Layer

/** The colours that a schematic is drawn in. */
class SchematicColors(
    /** Colours of layers, where they are other than KiCad's. */
    private val layers: Map<Layer, Color> = emptyMap(),
    val paper: Color = Color.ofBytes(red = 245, green = 244, blue = 239),
    val drawingSheet: Color = SYMBOLS,
) {
    operator fun get(layer: Layer): Color = layers[layer] ?: USUAL.getValue(layer)

    private companion object {
        val SYMBOLS = Color.ofBytes(red = 132, green = 0, blue = 0)
        val NAMES = Color.ofBytes(red = 0, green = 100, blue = 100)
        val FIELDS = Color.ofBytes(red = 132, green = 0, blue = 132)
        val BUSES = Color.ofBytes(red = 0, green = 0, blue = 132)
        val WIRES = Color.ofBytes(red = 0, green = 150, blue = 0)
        val PORTS = Color.ofBytes(red = 114, green = 86, blue = 0)
        val NONE = Color.ofBytes(red = 255, green = 255, blue = 255, alpha = 0.0)

        val USUAL = mapOf(
            Layer.NOTE_BACKGROUND to NONE,
            Layer.SHEET_BACKGROUND to NONE,
            Layer.SYMBOL_BACKGROUND to Color.ofBytes(red = 255, green = 255, blue = 194),
            Layer.PICTURE to SYMBOLS,
            Layer.SHEET to SYMBOLS,
            Layer.SYMBOL to SYMBOLS,
            Layer.PIN to SYMBOLS,
            Layer.BUS to BUSES,
            Layer.WIRE to WIRES,
            Layer.NOTE to Color.ofBytes(red = 0, green = 0, blue = 194),
            Layer.SHEET_FIELD to FIELDS,
            Layer.SHEET_PIN to NAMES,
            Layer.SHEET_NAME to NAMES,
            Layer.SHEET_FILE to PORTS,
            Layer.LOCAL_LABEL to Color.ofBytes(red = 15, green = 15, blue = 15),
            Layer.GLOBAL_LABEL to SYMBOLS,
            Layer.HIERARCHICAL_LABEL to PORTS,
            Layer.NO_CONNECT to BUSES,
            Layer.JUNCTION to WIRES,
            Layer.RULE_AREA to Color.ofBytes(red = 255, green = 0, blue = 0),
            Layer.DIRECTIVE_LABEL to Color.ofBytes(red = 72, green = 72, blue = 72),
            Layer.PAGE_REFERENCES to SYMBOLS,
            Layer.PIN_NAME to NAMES,
            Layer.PIN_NUMBER to Color.ofBytes(red = 169, green = 0, blue = 0),
            Layer.FIELD to FIELDS,
            Layer.VALUE to NAMES,
            Layer.REFERENCE to NAMES,
            Layer.NOT_FITTED to Color.ofBytes(red = 220, green = 9, blue = 13, alpha = 0.85),
            Layer.NOT_SIMULATED to Color.ofBytes(red = 194, green = 194, blue = 194, alpha = 0.95),
        )
    }
}
