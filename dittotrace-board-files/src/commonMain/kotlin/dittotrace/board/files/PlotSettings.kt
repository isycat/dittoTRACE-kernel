package dittotrace.board.files

import dittotrace.files.KicadReader
import dittotrace.files.anyText
import dittotrace.files.double
import dittotrace.files.int
import dittotrace.files.unexpected
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.toHex
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.formatNumber
import dittotrace.syntax.int
import dittotrace.syntax.list

/**
 * What boards say about how they are plotted, in the order of their files, with what holds where they say nothing.
 */
val PLOT_DEFAULTS: Map<String, String> = linkedMapOf(
    "layerselection" to "0x00000000_00000000_55555555_5755f5ff",
    "plot_on_all_layers_selection" to "0x00000000_00000000_00000000_00000000",
    "disableapertmacros" to "no",
    "usegerberextensions" to "no",
    "usegerberattributes" to "yes",
    "usegerberadvancedattributes" to "yes",
    "creategerberjobfile" to "yes",
    "gerberprecision" to "6",
    "dashed_line_dash_ratio" to "12",
    "dashed_line_gap_ratio" to "3",
    "svgprecision" to "4",
    "pngdpi" to "300",
    "pngantialias" to "yes",
    "plotframeref" to "no",
    "mode" to "1",
    "useauxorigin" to "no",
    "pdf_front_fp_property_popups" to "yes",
    "pdf_back_fp_property_popups" to "yes",
    "pdf_metadata" to "yes",
    "pdf_single_document" to "no",
    "dxfpolygonmode" to "yes",
    "dxfimperialunits" to "yes",
    "dxfusepcbnewfont" to "yes",
    "psnegative" to "no",
    "psa4output" to "no",
    "plot_black_and_white" to "yes",
    "sketchpadsonfab" to "no",
    "plotpadnumbers" to "no",
    "hidednponfab" to "no",
    "sketchdnponfab" to "yes",
    "crossoutdnponfab" to "yes",
    "subtractmaskfromsilk" to "no",
    "outputformat" to "1",
    "mirror" to "no",
    "drillshape" to "1",
    "scaleselection" to "1",
    "outputdirectory" to "",
)

private const val GERBER_PRECISION = "gerberprecision"
private const val DIRECTORY = "outputdirectory"
private const val ON_ALL_LAYERS = "plot_on_all_layers_selection"

/** Whether vias are left open in the mask, which only older files say here. */
internal const val VIAS_ON_MASK = "viasonmask"

/** The numbers and what they can be. */
private val LIMITS = mapOf(
    GERBER_PRECISION to 5..6,
    "svgprecision" to 3..6,
    "pngdpi" to 100..2400,
    "outputformat" to 0..6,
    "drillshape" to 0..2,
    "scaleselection" to 0..4,
)

/** What KiCad 11 was the first to say. */
private val NEW = setOf("pngdpi", "pngantialias")

internal fun SyntaxWriter.plotting(settings: Map<String, String>, frame: WriteFrame) = list("pcbplotparams") {
    for ((name, usual) in PLOT_DEFAULTS) {
        if (frame.isOlder && name in NEW) continue
        val value = settings[name] ?: usual
        if (name == GERBER_PRECISION && value == usual) continue
        list(name) { if (name == DIRECTORY) string(value) else word(value) }
    }
}

/** Reads the settings for plots. Those that are not known are left out. */
internal fun KicadReader.plotting(): Map<String, String> {
    val settings = mutableMapOf<String, String>()
    var plotsEdges = false
    while (next() != Token.CLOSE) {
        if (token != Token.OPEN) unexpected()
        next()
        val name = currentText()
        val usual = PLOT_DEFAULTS[name]
        when {
            name == "excludeedgelayer" -> plotsEdges = !plotFlag(anyText())
            name == VIAS_ON_MASK || usual == "yes" || usual == "no" -> settings[name] = if (plotFlag(anyText())) "yes" else "no"
            name in LIMITS -> settings[name] = int().coerceIn(LIMITS.getValue(name)).toString()
            usual == null || name == "mode" -> {
                skip()
                continue
            }
            name == DIRECTORY -> settings[name] = anyText()
            usual.startsWith("0x") -> settings[name] = plotLayers(anyText()).toFileHex()
            else -> settings[name] = formatNumber(double())
        }
        close()
    }
    if (plotsEdges) settings[ON_ALL_LAYERS] = (hexLayers(settings[ON_ALL_LAYERS].orEmpty()) + Layer.EDGE_CUTS).toFileHex()
    return settings
}

private fun KicadReader.plotFlag(text: String): Boolean = when (text) {
    "yes", "true" -> true
    "no", "false" -> false
    else -> unexpected()
}

private fun hexLayers(text: String): LayerSet {
    var layers = LayerSet.NONE
    val digits = text.removePrefix("0x").filter { it != '_' }.reversed()
    digits.forEachIndexed { i, digit ->
        val bits = digit.digitToIntOrNull(HEX) ?: 0
        for (bit in 0 until BITS_IN_DIGIT) if (bits shr bit and 1 == 1) layers += Layer(i * BITS_IN_DIGIT + bit)
    }
    return layers
}

private fun KicadReader.plotLayers(text: String): LayerSet = when {
    !text.startsWith("0x") -> LayerSet.ALL_COPPER + Layer.FRONT_SILK + Layer.BACK_SILK
    version >= Versions.NEW_LAYER_NUMBERS -> hexLayers(text)
    else -> hexLayers(text).let { old -> LayerSet.of(OLD_LAYERS.filterIndexed { number, _ -> Layer(number) in old }) }
}

private fun LayerSet.toFileHex() = "0x" + toHex()

private const val HEX = 16
private const val BITS_IN_DIGIT = 4

/** The layers by the numbers they had in older files. */
private val OLD_LAYERS: List<Layer> = listOf(Layer.FRONT_COPPER) + (1..Layer.MAX_COPPER - 2).map(Layer::inner) + listOf(
    Layer.BACK_COPPER,
    Layer.BACK_ADHESIVE,
    Layer.FRONT_ADHESIVE,
    Layer.BACK_PASTE,
    Layer.FRONT_PASTE,
    Layer.BACK_SILK,
    Layer.FRONT_SILK,
    Layer.BACK_MASK,
    Layer.FRONT_MASK,
    Layer.DRAWINGS,
    Layer.COMMENTS,
    Layer.ECO_1,
    Layer.ECO_2,
    Layer.EDGE_CUTS,
    Layer.MARGIN,
    Layer.BACK_COURTYARD,
    Layer.FRONT_COURTYARD,
    Layer.BACK_FABRICATION,
    Layer.FRONT_FABRICATION,
) + (1..9).map(Layer::user) + Layer.RESCUE
