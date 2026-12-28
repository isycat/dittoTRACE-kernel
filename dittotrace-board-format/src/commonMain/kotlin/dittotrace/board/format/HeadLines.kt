package dittotrace.board.format

import dittotrace.board.DielectricModel
import dittotrace.board.DrillSymbols
import dittotrace.drawing.format.Words
import dittotrace.yaml.ValueKind

/** What the solder mask is like. */
internal object MaskForm : Words() {
    val expansion = length("expansion")
    val minWidth = length("thinnest")
    val allowsBridges = flag("bridges")
}

/** What the solder paste is like: how much smaller it is than the pads, also as a share of their size. */
internal object PasteForm : Words() {
    val margin = length("margin")
    val ratio = number("share")
}

/** What is done with the vias that do not say otherwise. */
internal object ViaFinishForm : Words() {
    val masks = word("masked", SIDES)
    val covers = word("covered", SIDES)
    val plugs = word("plugged", SIDES)
    val isFilled = flag("filled")
    val isCapped = flag("capped")
}

/** One sheet of a layer of the stack, but for its material and its colour, which are free texts. */
internal object SheetForm : Words() {
    val thickness = length("thickness")
    val isLocked = flag("fixed")
    val epsilon = number("er")
    val lossTangent = number("loss")

    /** In hertz. */
    val frequency = number("frequency")
    val model = word("model", ValueKind.choice(DielectricModel.entries))
}

/** How holes are marked in drawings. */
internal object DrillMarkForm : Words() {
    val policy = word("with", ValueKind.choice(DrillSymbols.Policy.entries))
    val size = length("size")
    val lineWidth = length("width")
    val changesMarks = flag("not-lasting")
    val platedTolerance = word("plated", ValueKind.LENGTH and ValueKind.LENGTH)
    val unplatedTolerance = word("unplated", ValueKind.LENGTH and ValueKind.LENGTH)
}

/** `plated 0.3 0.05 0.05`: how far holes of one size may be wider and narrower. */
internal class HoleToleranceForm(val isPlated: Boolean) : Words(if (isPlated) "plated" else "unplated") {
    val diameter = first("diameter", ValueKind.LENGTH)
    val plus = first("wider", ValueKind.LENGTH)
    val minus = first("narrower", ValueKind.LENGTH)
}

internal val HOLE_TOLERANCES = listOf(HoleToleranceForm(isPlated = true), HoleToleranceForm(isPlated = false))

/** The word for a layer of the stack that is no layer of the board. */
internal const val INSULATION = "insulation"
