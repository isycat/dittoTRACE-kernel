package dittotrace.board.format

import dittotrace.barcode.Redundancy
import dittotrace.board.Barcode
import dittotrace.board.Dimension
import dittotrace.board.LocalGrid
import dittotrace.board.TableUnit
import dittotrace.drawing.LineStyle
import dittotrace.drawing.TextFormat
import dittotrace.drawing.format.FigureKind
import dittotrace.drawing.format.FigureWords
import dittotrace.drawing.format.GraphicWords
import dittotrace.drawing.format.StrokeWords
import dittotrace.drawing.format.TextWords
import dittotrace.drawing.format.Words
import dittotrace.model.Layer
import dittotrace.yaml.ValueKind

/** A line with what every item can say after all else. */
internal open class ItemForm(start: String = "") : Words(start) {
    val isLocked = lastWord("locked", ValueKind.NONE)
    val id = lastWord("id", ValueKind.ID)
}

/** `circle 30,12 radius 1.5 width 0.1`: a shape on a board. */
internal class ShapeForm(kind: FigureKind) : ItemForm(kind.word) {
    val figure = FigureWords(this, kind)
    val graphic = GraphicWords(this, kind, LineStyle.SOLID)
    val hasMaskOpening = flag("bare")
    val maskMargin = length("mask-margin")

    companion object {
        val ALL: Map<FigureKind, ShapeForm> = FigureKind.entries.associateWith { ShapeForm(it) }
    }
}

/** A text of its own on a board. */
internal object BoardTextForm : PlacedTextForm(USUAL_TEXT, Layer.UNDEFINED)

/** How a text in a box or in a cell of a table looks. */
internal object BoxForm : ItemForm() {
    val look = TextWords(this, TextFormat(USUAL_TEXT.size, thickness = USUAL_TEXT.thickness))
    val margin = length("margin")
    val margins = word("margins", ValueKind.LENGTH and ValueKind.LENGTH and (ValueKind.LENGTH and ValueKind.LENGTH))
    val layer = word("on", ValueKind.LAYER)
    val hasNoBorder = flag("no-border")
    val border = StrokeWords(this, LineStyle.SOLID, "border-")
    val isKnockout = flag("cut-out")
}

/** The lines around a table or between its cells. */
internal class TableLinesForm(first: String, second: String) : Words() {
    val hasNoFirst = flag(first)
    val hasNoSecond = flag(second)
    val stroke = StrokeWords(this, LineStyle.SOLID)
}

/** Where a table is, how it is turned, and in which unit it gives lengths if it is made from the board. */
internal object TableForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val angle = word("turned", ValueKind.ANGLE)
    val unit = word("unit", ValueKind.choice(TableUnit.entries))
    val precision = word("digits", ValueKind.COUNT)
}

/** What a table of holes leaves out, and in which of its columns their marks are. */
internal object HolesForm : Words() {
    val isWithoutPlated = flag("no-plated")
    val isWithoutUnplated = flag("no-unplated")
    val isWithoutVias = flag("no-vias")
    val isWithoutSlots = flag("no-slots")
    val isWithoutBackDrills = flag("no-back-drills")
    val isWithoutCastellated = flag("no-castellated")
    val isWithoutTotals = flag("no-totals")
    val markColumn = word("marks-in", ValueKind.COUNT)
}

internal object PictureForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val scale = number("scale")
    val rotation = word("turned", ValueKind.ANGLE)
    val opacity = number("opacity")
}

internal object BarcodeForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val size = first("width,height", ValueKind.PLACE)
    val kind = word("kind", ValueKind.choice(Barcode.Kind.entries))
    val angle = word("turned", ValueKind.ANGLE)
    val textHeight = length("text-size")
    val redundancy = word("spare", ValueKind.choice(Redundancy.entries))
    val hasNoText = flag("no-text")
    val isKnockout = flag("cut-out")
    val margin = word("margin", ValueKind.PLACE)
}

/** `aligned 1,2 3,4 height 5`: a length written on the board, by its [kind]. */
internal class DimensionForm(kind: Dimension.Kind) : ItemForm(wordOf(kind)) {
    val from = first("x,y", ValueKind.PLACE)
    val to = first("x,y", ValueKind.PLACE)
    val isVertical = if (kind is Dimension.Orthogonal) flag("vertical") else null
    val height = if (kind is Dimension.Straight) length("height") else null
    val leaderLength = if (kind is Dimension.Radial) length("leader") else null
    val frame = if (kind is Dimension.Leader) word("frame", ValueKind.choice(Dimension.Leader.Frame.entries)) else null
    val width = length("width")
    val arrowLength = length("arrows")
    val arrowsPointIn = if (kind is Dimension.Straight) flag("arrows-in") else null
    val extensionHeight = if (kind is Dimension.Straight) length("extension") else null
    val extensionOffset = length("offset")
    val textPlace = word("text", ValueKind.choice(Dimension.TextPlace.entries))
    val isTextTurnedFreely = flag("text-turned-freely")
    val unit = word("unit", ValueKind.choice(Dimension.Unit.entries))
    val unitStyle = word("unit-shown", ValueKind.choice(Dimension.UnitStyle.entries))
    val precision =
        word(
            "digits",
            ValueKind.choice(
                Dimension.Precision.entries.associateBy {
                    "${it.places}${if (it.dependsOnUnit) "-by-unit" else ""}"
                },
            ),
        )
    val dropsZeros = flag("no-end-zeros")

    companion object {
        /** The forms, each with a dimension of its kind that has all as usual. */
        val ALL: Map<Dimension.Kind, DimensionForm> = listOf(
            Dimension.Aligned(),
            Dimension.Orthogonal(),
            Dimension.Radial(),
            Dimension.Leader(),
            Dimension.Center,
        ).associateWith { DimensionForm(it) }

        private fun wordOf(kind: Dimension.Kind) = when (kind) {
            is Dimension.Aligned -> "aligned"
            is Dimension.Orthogonal -> "orthogonal"
            is Dimension.Radial -> "radial"
            is Dimension.Leader -> "leader"
            is Dimension.Center -> "center"
        }
    }
}

/** `target 10,20`: a cross by which layers are put over each other. */
internal object TargetForm : ItemForm("target") {
    val at = first("x,y", ValueKind.PLACE)
    val size = length("size")
    val width = length("width")
    val isSlanted = flag("slanted")
}

/** `point 10,20`: a place to measure and snap to. */
internal object PointForm : ItemForm("point") {
    val at = first("x,y", ValueKind.PLACE)
    val size = length("size")
}

/** `drill-map 0,0`: the marks of holes, so far beside the board. */
internal object DrillMapForm : ItemForm("drill-map") {
    val offset = first("x,y", ValueKind.PLACE)
    val markSize = length("size")
    val span = word("between", ValueKind.LAYER and ValueKind.LAYER)
    val isBackDrill = flag("back-drill")
    val isUnplated = flag("unplated")
    val hidesSlots = flag("no-slots")
    val hasGuideCross = flag("cross")
}

/** A grid of its own for a part of the board. */
internal sealed class GridForm(start: String) : ItemForm(start) {
    val at = first("x,y", ValueKind.PLACE)
    val rotation = word("turned", ValueKind.ANGLE)
    val priority = word("priority", ValueKind.COUNT)
    val tickInterval = word("ticks", ValueKind.COUNT)
    val leavesCursor = flag("not-cursor")
    val leavesTracks = flag("not-tracks")
    val leavesFootprints = flag("not-parts")

    /** `square 10,20 50,50 1,1`. */
    object Square : GridForm("square") {
        val extent = first("width,height", ValueKind.PLACE)
        val spacing = first("spacing,spacing", ValueKind.PLACE)
    }

    /** `polar 10,20 50 360 5 15`. */
    object Polar : GridForm("polar") {
        val radius = first("radius", ValueKind.LENGTH)
        val sweep = first("degrees", ValueKind.ANGLE)
        val ringSpacing = first("spacing", ValueKind.LENGTH)
        val angleSpacing = first("degrees", ValueKind.ANGLE)
    }
}
