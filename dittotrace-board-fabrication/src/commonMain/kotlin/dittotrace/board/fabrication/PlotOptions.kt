package dittotrace.board.fabrication

import dittotrace.board.Board
import dittotrace.drawing.DashLengths
import dittotrace.gerber.GerberFormat

/** What is drawn on the layers of a board, and how. */
data class PlotOptions(
    val format: GerberFormat = GerberFormat(),
    /** Whether places are counted from the point the board sets for its drill and placement files, and not from that of its sheet. */
    val isFromOrigin: Boolean = false,
    val showsReferences: Boolean = true,
    val showsValues: Boolean = true,
    /** Whether the texts of footprints are drawn, references and values among them. */
    val showsFootprintTexts: Boolean = true,
    /** Whether the print stops where the solder mask is open. */
    val keepsSilkOffOpenings: Boolean = false,
    /** What is done on the fabrication layers with parts that are not fitted. */
    val unfitted: Unfitted = Unfitted(),
    val dashes: DashLengths = DashLengths(),
) {
    /** How parts that are not fitted are shown on the fabrication layers. */
    data class Unfitted(val isHidden: Boolean = false, val isOutlined: Boolean = true, val isCrossedOut: Boolean = true)

    companion object {
        /** The options that [board] was last plotted with. */
        fun of(board: Board): PlotOptions {
            val saved = board.setup.plotting
            fun flag(name: String) = saved[name] == "yes"
            fun isNotOff(name: String) = saved[name] != "no"
            fun ratio(name: String, usual: Double) = saved[name]?.toDoubleOrNull() ?: usual
            val usual = DashLengths()
            return PlotOptions(
                GerberFormat(
                    decimals = saved["gerberprecision"]?.toIntOrNull() ?: GerberFormat().decimals,
                    isExtended = isNotOff("usegerberattributes"),
                    hasNets = isNotOff("usegerberadvancedattributes"),
                    hasMacros = !flag("disableapertmacros"),
                ),
                isFromOrigin = flag("useauxorigin"),
                keepsSilkOffOpenings = flag("subtractmaskfromsilk"),
                unfitted = Unfitted(flag("hidednponfab"), isNotOff("sketchdnponfab"), isNotOff("crossoutdnponfab")),
                dashes = DashLengths(ratio("dashed_line_dash_ratio", usual.dash), ratio("dashed_line_gap_ratio", usual.gap)),
            )
        }
    }
}
