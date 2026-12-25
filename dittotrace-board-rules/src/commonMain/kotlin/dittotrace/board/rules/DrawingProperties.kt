package dittotrace.board.rules

import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.rules.RuleValue.Companion.of
import dittotrace.board.view.DimensionForm
import dittotrace.board.view.DrawnItem
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineEnding
import dittotrace.drawing.StrokeFont
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Point

private val Figure.isOpen: Boolean get() = when (this) {
    is Figure.Circle, is Figure.Rectangle -> false
    is Figure.Ellipse -> startAngle != null
    is Figure.Polygon -> !line.isClosed
    is Figure.Bezier -> start != end
    is Figure.Segment, is Figure.Arc -> true
}

internal fun PropertyList.addShapes() = section(ItemKind.SHAPE, cast = { it.item as BoardShape }) {
    fun polygon(name: String, value: (Point) -> Int) = place(name) {
        when (val figure = it.figure) {
            is Figure.Polygon -> of(value(figure.line[0]))
            is Figure.Ellipse -> of(value(figure.center))
            else -> RuleValue.Missing
        }
    }
    polygon("Position X") { it.x }
    polygon("Position Y") { it.y }
    fun end(name: String, start: Boolean, value: (Point) -> Int) = place(name) {
        ends(it.figure)?.let { of(value(if (start) it.first else it.second)) }
            ?: RuleValue.Missing
    }
    end("Start X", true) { it.x }
    end("Start Y", true) { it.y }
    end("End X", false) { it.x }
    end("End Y", false) { it.y }
    addMeasures()
    say("Line Width") { of(it.graphic.stroke.width) }
    say("Line Style") { lineStyle(it.graphic.stroke.style) }
    say("Fill") {
        given(it.figure !is Figure.Segment && it.figure !is Figure.Arc && it.figure !is Figure.Bezier && !it.figure.isPartOfEllipse) {
            fill(it.graphic.fill)
        }
    }
    fun ending(side: String, value: (BoardShape) -> LineEnding) {
        say("$side Length") { given(it.figure.isOpen) { of(value(it).length) } }
        say("$side Width") { given(it.figure.isOpen) { of(value(it).width) } }
        say("$side Stroke Width") { given(it.figure.isOpen) { of(value(it).stroke.width) } }
        say("$side Shape") {
            given(it.figure.isOpen) {
                of(
                    when (value(it).style) {
                        LineEnding.Style.NONE -> "None"
                        LineEnding.Style.ARROW -> "Arrow"
                        LineEnding.Style.CIRCLE -> "Circle"
                        LineEnding.Style.SQUARE -> "Square"
                        LineEnding.Style.ARROW_OPEN -> "Open Arrow"
                    },
                )
            }
        }
    }
    ending("Start") { it.graphic.startEnding }
    ending("End") { it.graphic.endEnding }
    say("Soldermask") { given(it.layer.isOuterCopper) { of(it.hasMaskOpening) } }
    say("Soldermask Margin Override") { given(it.layer.isOuterCopper) { of(it.maskMargin) } }
}

private val Figure.isPartOfEllipse: Boolean get() = this is Figure.Ellipse && startAngle != null

/** Where a figure starts and ends that rules know the ends of. */
private fun ends(figure: Figure): Pair<Point, Point>? = when (figure) {
    is Figure.Segment -> figure.start to figure.end
    is Figure.Rectangle -> figure.start to figure.end
    is Figure.Arc -> figure.start to figure.end
    is Figure.Bezier -> figure.start to figure.end
    is Figure.Circle, is Figure.Ellipse, is Figure.Polygon -> null
}

private inline fun <reified F : Figure> PropertySection<BoardShape>.sayOf(
    name: String,
    isPlace: Boolean = false,
    crossinline value: (F) -> RuleValue,
) = say(name, isPlace) { shape -> (shape.figure as? F)?.let { value(it) } ?: RuleValue.Missing }

private fun PropertySection<BoardShape>.addMeasures() {
    sayOf<Figure.Circle>("Center X", isPlace = true) { of(it.center.x) }
    sayOf<Figure.Circle>("Center Y", isPlace = true) { of(it.center.y) }
    sayOf<Figure.Circle>("Radius") { of(it.radius) }
    sayOf<Figure.Rectangle>("Width") { of(it.end.x - it.start.x) }
    sayOf<Figure.Rectangle>("Height") { of(it.end.y - it.start.y) }
    sayOf<Figure.Rectangle>("Corner Radius") { of(it.cornerRadius) }
    sayOf<Figure.Ellipse>("Major Radius") { of(it.majorRadius) }
    sayOf<Figure.Ellipse>("Minor Radius") { of(it.minorRadius) }
    sayOf<Figure.Ellipse>("Ellipse Rotation") { of(it.rotation.degrees) }
    sayOf<Figure.Ellipse>("Arc Start Angle") { angle(it.startAngle) }
    sayOf<Figure.Ellipse>("Arc End Angle") { angle(it.endAngle) }
    sayOf<Figure.Arc>("Angle") { of(it.sweep.degrees) }
}

private fun angle(angle: Angle?): RuleValue = if (angle == null) RuleValue.Missing else of(angle.degrees)

private fun fill(fill: Fill): RuleValue = of(
    when (fill.kind) {
        Fill.Kind.NONE -> "None"
        Fill.Kind.HATCH -> "Hatch"
        Fill.Kind.REVERSE_HATCH -> "Reverse Hatch"
        Fill.Kind.CROSS_HATCH -> "Cross-hatch"
        Fill.Kind.OUTLINE, Fill.Kind.BACKGROUND, Fill.Kind.COLOR -> "Solid"
    },
)

private fun PropertySection<TextFormat>.addFormat() {
    say("Orientation") { of(it.angle.degrees) }
    say("Font") { of(it.face ?: StrokeFont.name) }
    say("Auto Thickness") { of(it.hasAutomaticThickness) }
    say("Thickness") { of(if (it.hasAutomaticThickness) it.penWidth() else it.thickness) }
    say("Italic") { of(it.isItalic) }
    say("Bold") { of(it.isBold) }
    say("Mirrored") { of(it.isMirrored) }
    say("Width") { of(it.size.x) }
    say("Height") { of(it.size.y) }
    say("Horizontal Justification") {
        of(
            when (it.horizontal) {
                HorizontalAlign.LEFT -> "Left"
                HorizontalAlign.CENTER -> "Center"
                HorizontalAlign.RIGHT -> "Right"
            },
        )
    }
    say("Vertical Justification") {
        of(
            when (it.vertical) {
                VerticalAlign.TOP -> "Top"
                VerticalAlign.CENTER -> "Center"
                VerticalAlign.BOTTOM -> "Bottom"
            },
        )
    }
}

internal fun PropertyList.addTexts() {
    section(ItemKind.TEXT, ItemKind.FIELD, cast = { (it.item as BoardText).content.format }) { addFormat() }
    section(ItemKind.TEXT_BOX, cast = { (it.item as BoardTextBox).content.format }) { addFormat() }
    section(ItemKind.TEXT, ItemKind.FIELD, cast = { it.item as BoardText }) {
        place("Position X") { of(it.at.x) }
        place("Position Y") { of(it.at.y) }
        say("Text") { of(it.content.text) }
        say("Knockout") { of(it.isKnockout) }
    }
    for (kind in listOf(ItemKind.TEXT, ItemKind.FIELD)) {
        add(kind, "Keep Upright") { item, _ -> given(item.parent != null) { of((item.item as BoardText).content.format.isKeptUpright) } }
    }
    add(ItemKind.FIELD, "Name") { item, _ -> of(item.footprint?.fields?.getOrNull(item.key.index)?.name.orEmpty()) }
    add(ItemKind.FIELD, "Visible") { item, _ -> of(item.footprint?.fields?.getOrNull(item.key.index)?.isVisible != false) }
    section(ItemKind.TEXT_BOX, cast = { it.item as BoardTextBox }) {
        say("Text") { of(it.content.text) }
        say("Knockout") { of(it.isKnockout) }
        say("Border") { of(it.hasBorder) }
        say("Border Style") { lineStyle(it.border.style) }
        say("Border Width") { of(it.border.width) }
        say("Margin Left") { of(it.margins.left) }
        say("Margin Top") { of(it.margins.top) }
        say("Margin Right") { of(it.margins.right) }
        say("Margin Bottom") { of(it.margins.bottom) }
    }
}

internal fun PropertyList.addDimensions() {
    section(ItemKind.DIMENSION, cast = { (it.item as Dimension).text.content.format }) { addFormat() }
    section(ItemKind.DIMENSION, cast = { it.item as Dimension }) {
        place("Position X") { of(it.start.x) }
        place("Position Y") { of(it.start.y) }
        say("Text") { given(it.kind is Dimension.Leader) { of(it.value.override.orEmpty()) } }
        say("Override Text") { given(it.kind is Dimension.Center) { of(it.value.override.orEmpty()) } }
        say("Prefix") { given(it.isMeasured) { of(it.value.prefix) } }
        say("Suffix") { given(it.isMeasured) { of(it.value.suffix) } }
        say("Suppress Trailing Zeroes") { given(it.isMeasured) { of(it.value.dropsZeros) } }
        say("Value Mode") {
            given(it.isMeasured && it.kind !is Dimension.Center) {
                of(
                    if (it.value.override ==
                        null
                    ) {
                        "Driven"
                    } else {
                        "Arbitrary"
                    },
                )
            }
        }
        addUnits()
        say("Line Thickness") { of(it.lines.width) }
        say("Arrow Length") { given(it.kind !is Dimension.Center) { of(it.lines.arrowLength) } }
        say("Extension Line Offset") { of(it.lines.extensionOffset) }
        say("Text Position") {
            given(it.isMeasured) {
                of(
                    when (it.lines.textPlace) {
                        Dimension.TextPlace.OUTSIDE -> "Outside"
                        Dimension.TextPlace.IN_LINE -> "Inline"
                        Dimension.TextPlace.FREE -> "Manual"
                    },
                )
            }
        }
        say("Keep Aligned with Dimension") { given(it.isMeasured) { of(it.lines.keepsTextAligned) } }
        fun straight(name: String, value: (Dimension.Straight) -> Int) =
            say(name) { (it.kind as? Dimension.Straight)?.let { kind -> of(value(kind)) } ?: RuleValue.Missing }
        straight("Crossbar Height") { it.height }
        straight("Extension Line Overshoot") { it.extensionHeight }
        say("Leader Length") { (it.kind as? Dimension.Radial)?.let { kind -> of(kind.leaderLength) } ?: RuleValue.Missing }
        say("Text Frame") {
            when ((it.kind as? Dimension.Leader)?.frame) {
                null -> RuleValue.Missing
                Dimension.Leader.Frame.NONE -> of("None")
                Dimension.Leader.Frame.RECTANGLE -> of("Rectangle")
                Dimension.Leader.Frame.CIRCLE -> of("Circle")
                Dimension.Leader.Frame.ROUNDED_RECTANGLE -> of("Rounded rectangle")
            }
        }
    }
    add(ItemKind.DIMENSION, "Value") { item, _ ->
        val dimension = item.item as Dimension
        given(dimension.isMeasured && dimension.kind !is Dimension.Center) {
            of(dimension.value.override ?: ((item as? DrawnItem)?.form as? DimensionForm)?.text?.text.orEmpty())
        }
    }
}

private val Dimension.isMeasured: Boolean get() = kind !is Dimension.Leader

private fun PropertySection<Dimension>.addUnits() {
    say("Units") {
        given(it.isMeasured) {
            of(
                when (it.value.unit) {
                    Dimension.Unit.INCH -> "Inches"
                    Dimension.Unit.MIL -> "Mils"
                    Dimension.Unit.MILLIMETRE -> "Millimeters"
                    Dimension.Unit.AUTOMATIC -> "Automatic"
                },
            )
        }
    }
    say("Units Format") {
        given(it.isMeasured) {
            of(
                when (it.value.unitStyle) {
                    Dimension.UnitStyle.NONE -> "1234.0"
                    Dimension.UnitStyle.BARE -> "1234.0 mm"
                    Dimension.UnitStyle.IN_BRACKETS -> "1234.0 (mm)"
                },
            )
        }
    }
    say("Precision") { given(it.isMeasured) { of(label(it.value.precision)) } }
}

private fun label(precision: Dimension.Precision): String = when (precision) {
    Dimension.Precision.V_VV -> "0.00 in / 0 mils / 0.0 mm"
    Dimension.Precision.V_VVV -> "0.000 / 0 / 0.00"
    Dimension.Precision.V_VVVV -> "0.0000 / 0.0 / 0.000"
    Dimension.Precision.V_VVVVV -> "0.00000 / 0.00 / 0.0000"
    else -> if (precision.places == 0) "0" else "0." + "0".repeat(precision.places)
}
