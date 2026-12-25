package dittotrace.schematic

import dittotrace.drawing.Graphic
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.geometry.normalized180

/** How far the lines that stand for a curve may be off when it is turned. */
private const val CURVE_ERROR = 50

/** A quarter turn against the clock, or a mirroring where [flip] is given. An orientation is some of these, one after another. */
private class Step(val flip: Flip?) {
    /** Whether a text that lies across, or else one that stands, has its ends change places. */
    fun swapsEnds(isUpright: Boolean) = if (isUpright) flip == Flip.TOP_BOTTOM || flip == null else flip == Flip.LEFT_RIGHT

    /** Whether such a text has its top and its bottom change places. */
    fun swapsSides(isUpright: Boolean) = if (isUpright) flip == Flip.LEFT_RIGHT else flip == Flip.TOP_BOTTOM
}

private val SymbolOrientation.steps: List<Step>
    get() = List(quarters) { Step(null) } +
        if (isMirrored) listOf(Step(if (isMirroredSideways) Flip.LEFT_RIGHT else Flip.TOP_BOTTOM)) else emptyList()

val TextFormat.isUpright: Boolean get() = angle.normalized180() == Angle.QUARTER || angle.normalized180() == -Angle.QUARTER

private fun Step.turn(format: TextFormat, sides: Boolean): TextFormat {
    val upright = format.isUpright
    return format.copy(
        angle = if ((flip == null) != upright) Angle.QUARTER else Angle.ZERO,
        horizontal = if (swapsEnds(upright)) format.horizontal.flipped else format.horizontal,
        vertical = if (sides && swapsSides(upright)) format.vertical.flipped else format.vertical,
    )
}

/**
 * The format of a text that covers what this one does, turned as [by] says, and still reads from the left or from below.
 * Without [sides], the text stays on the side of its line that it is on.
 */
fun TextFormat.turned(by: SymbolOrientation, sides: Boolean = true): TextFormat =
    by.steps.fold(this) { format, step -> step.turn(format, sides) }

private fun StyledText.turned(by: SymbolOrientation, sides: Boolean) = copy(format = format.turned(by, sides))

/** Where [p] comes to when what is about [center] turns as this says. */
fun SymbolOrientation.apply(p: Point, center: Point): Point = center + apply(p - center)

private fun SymbolOrientation.apply(box: Box, center: Point): Box = Box.ofCorners(apply(box.origin, center), apply(box.end, center))

fun Graphic.turned(by: SymbolOrientation, center: Point): Graphic = by.steps.fold(this) { graphic, step ->
    if (step.flip == null) graphic.rotated(center, Angle.QUARTER, CURVE_ERROR) else graphic.mirrored(center, step.flip)
}

/** The box turned, with its text turned by a quarter where the box is and only then. */
fun TextBoxContent.turned(by: SymbolOrientation, center: Point): TextBoxContent = by.steps.fold(this) { box, step ->
    val upright = box.content.format.isUpright
    val format = box.content.format
    if (step.flip == null) {
        box.copy(
            content = box.content.copy(format = format.copy(angle = if (upright) Angle.ZERO else Angle.QUARTER)),
            start = SymbolOrientation.TURN_90.apply(box.start, center),
            end = SymbolOrientation.TURN_90.apply(box.end, center),
        )
    } else {
        val mirror = if (step.flip == Flip.LEFT_RIGHT) SymbolOrientation.MIRROR_Y else SymbolOrientation.MIRROR_X
        box.copy(
            content = box.content.copy(format = step.turn(format, sides = false)),
            start = mirror.apply(box.start, center),
            end = mirror.apply(box.end, center),
        )
    }
}

private fun Field.turned(by: SymbolOrientation, center: Point) = copy(content = content.turned(by, true), at = by.apply(at, center))

fun PinDirection.turned(by: SymbolOrientation): PinDirection {
    val turned = by.apply(step)
    return PinDirection.entries.first { it.step == turned }
}

/** An item of a library symbol as it is drawn for a symbol that lies as [by] says at [at]. */
fun LibraryItem.placed(by: SymbolOrientation, at: Point): LibraryItem {
    fun put(p: Point) = at + by.apply(p)
    return when (this) {
        is LibraryGraphic -> copy(graphic = graphic.turned(by, Point.ZERO).moved(at))
        is LibraryText -> copy(content = content.turned(by, true), at = put(this.at))
        is LibraryTextBox -> copy(box = box.turned(by, Point.ZERO).moved(at))
        is LibraryPin -> copy(at = put(this.at), direction = direction.turned(by))
    }
}

fun TextBoxContent.moved(by: Point): TextBoxContent = copy(start = start + by, end = end + by)

private fun SheetSide.turned(by: SymbolOrientation): SheetSide {
    fun SheetSide.outward() = when (this) {
        SheetSide.LEFT -> PinDirection.LEFT
        SheetSide.RIGHT -> PinDirection.RIGHT
        SheetSide.TOP -> PinDirection.UP
        SheetSide.BOTTOM -> PinDirection.DOWN
    }
    val outward = outward().turned(by)
    return SheetSide.entries.first { it.outward() == outward }
}

/** This pin on [side] of its sheet, its name running into the sheet. */
fun SheetPin.on(side: SheetSide): SheetPin =
    if (side == this.side) this else copy(side = side, content = content.copy(format = side.spin.applyTo(content.format)))

private fun Sheet.turned(by: SymbolOrientation, center: Point, style: DrawingStyle): Sheet {
    val turned = by.apply(box, center)
    val sheet = copy(
        at = turned.origin,
        size = turned.end - turned.origin,
        pins = pins.map { it.on(it.side.turned(by)).copy(at = by.apply(it.at, center)) },
        fields = fields.map { it.turned(by, center) },
    )
    return if (areFieldsAutoplaced) sheet.withFieldsPlaced(style) else sheet
}

/** The way the text of a directive label goes is across its pin, so it turns as the pin does. */
private fun Label.turnedFormat(by: SymbolOrientation): TextFormat {
    if (kind != Label.Kind.DIRECTIVE) return content.format.turned(by, sides = false)
    val pin = when (spin) {
        Spin.RIGHT -> PinDirection.UP
        Spin.LEFT -> PinDirection.DOWN
        Spin.UP -> PinDirection.LEFT
        Spin.BOTTOM -> PinDirection.RIGHT
    }.turned(by)
    return when (pin) {
        PinDirection.UP -> Spin.RIGHT
        PinDirection.DOWN -> Spin.LEFT
        PinDirection.LEFT -> Spin.UP
        PinDirection.RIGHT -> Spin.BOTTOM
    }.applyTo(content.format)
}

private fun TextTable.turned(by: SymbolOrientation, center: Point): TextTable {
    val middle = box.center
    val lies = if (by.quarters % 2 == 0) this else laidOut(!isUpright)
    return lies.moved(by.apply(middle, center) - lies.box.center)
}

/**
 * This turned about [center] as [by] says, as if it had been drawn so: texts still read from the left or from below. A table
 * turns by a quarter or not at all, and a picture is not turned over. Fields that are placed by themselves are placed again,
 * but for those of symbols, which depends on what is beside the symbol.
 */
fun SchematicItem.turned(by: SymbolOrientation, center: Point, style: DrawingStyle): SchematicItem {
    fun put(p: Point) = by.apply(p, center)
    return when (this) {
        is Junction -> copy(at = put(at))
        is NoConnect -> copy(at = put(at))
        is BusEntry -> copy(at = put(at), size = by.apply(size))
        is Line -> copy(start = put(start), end = put(end))
        is Drawing -> copy(graphic = graphic.turned(by, center))
        is RuleArea -> copy(graphic = graphic.turned(by, center))
        is Picture -> copy(
            at = put(at),
            rotation = (rotation + Angle.QUARTER * by.quarters.toDouble()).let { if (by.isMirrored) Angle.ZERO - it else it }.normalized(),
        )
        is Note -> copy(at = put(at), content = content.turned(by, sides = false))
        is TextBox -> copy(box = box.turned(by, center))
        is TextTable -> turned(by, center)
        is Label -> copy(
            at = put(at),
            content = content.copy(format = turnedFormat(by)),
            fields = fields.map { it.turned(by, center) },
        ).let { if (areFieldsAutoplaced) it.withFieldsPlaced(style) else it }
        is Sheet -> turned(by, center, style)
        is Symbol -> copy(at = put(at), orientation = orientation + by, fields = fields.map { it.copy(at = put(it.at)) })
        is Group -> this
    }
}

/** This moved by [offset], with all that belongs to it. */
fun SchematicItem.moved(offset: Point): SchematicItem = when (this) {
    is Junction -> copy(at = at + offset)
    is NoConnect -> copy(at = at + offset)
    is BusEntry -> copy(at = at + offset)
    is Line -> copy(start = start + offset, end = end + offset)
    is Drawing -> copy(graphic = graphic.moved(offset))
    is RuleArea -> copy(graphic = graphic.moved(offset))
    is Picture -> copy(at = at + offset)
    is Note -> copy(at = at + offset)
    is TextBox -> copy(box = box.moved(offset))
    is TextTable -> moved(offset)
    is Label -> copy(at = at + offset, fields = fields.map { it.moved(offset) })
    is Sheet -> copy(at = at + offset, fields = fields.map { it.moved(offset) }, pins = pins.map { it.copy(at = it.at + offset) })
    is Symbol -> copy(at = at + offset, fields = fields.map { it.moved(offset) })
    is Group -> this
}

private fun Field.moved(offset: Point) = copy(at = at + offset)

private fun TextTable.moved(offset: Point) = copy(cells = cells.map { it.copy(box = it.box.moved(offset)) })
