package dittotrace.schematic.view

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineStyle
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.Stroke
import dittotrace.drawing.box
import dittotrace.drawing.pictureSize
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.nets.NetClass
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Note
import dittotrace.schematic.Picture
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextTable
import dittotrace.schematic.body
import dittotrace.schematic.extent
import dittotrace.schematic.fieldBoxes

/** How lines look that do not say so themselves: as the class of their net has it, or the [usual] one where that is not known. */
internal class Pens(val style: DrawingStyle, private val usual: NetClass, private val classOf: (Uuid) -> NetClass?) {
    private fun wire(id: Uuid): Int = (classOf(id) ?: usual).wireWidth ?: style.lineWidth

    private fun bus(id: Uuid): Int = (classOf(id) ?: usual).busWidth ?: (2 * style.lineWidth)

    /** The colour of the net of [id]. */
    fun color(id: Uuid): Color = (classOf(id) ?: usual).schematicColor

    /** [stroke] as a line of the net of [id] is drawn. */
    fun inked(stroke: Stroke, id: Uuid, width: Int): Stroke {
        val look = classOf(id) ?: usual
        return Stroke(
            width,
            if (stroke.style == LineStyle.DEFAULT) look.lineStyle ?: LineStyle.SOLID else stroke.style,
            if (stroke.color == Color.UNSPECIFIED) look.schematicColor else stroke.color,
        )
    }

    fun of(stroke: Stroke): Int = if (stroke.width > 0) stroke.width else style.lineWidth

    fun of(line: Line): Int = when {
        line.stroke.width > 0 -> line.stroke.width
        line.kind == Line.Kind.BUS -> bus(line.id)
        line.kind == Line.Kind.WIRE -> wire(line.id)
        else -> style.lineWidth
    }

    fun of(entry: BusEntry): Int = if (entry.stroke.width > 0) {
        entry.stroke.width
    } else if (entry.joinsBuses) {
        bus(entry.id)
    } else {
        wire(entry.id)
    }

    fun of(graphic: Graphic): Graphic =
        if (graphic.stroke.width == 0) graphic.copy(stroke = graphic.stroke.copy(width = style.lineWidth)) else graphic

    /** Half the width of a dot. */
    fun radius(dot: Junction): Int {
        val wire = wire(dot.id)
        val size = if (dot.diameter != 0) dot.diameter else maxOf((wire * style.junctionScale).rounded(), 1)
        return maxOf((if (size == 1) size else maxOf(size, (wire * LEAST_DOT).toInt())) / 2, 1)
    }

    /** Half the width of the cross that says not to connect a point. */
    val cross: Int get() = maxOf(CROSS_SIZE, 3 * style.lineWidth) / 2

    private companion object {
        /** The least size of a dot by the width of the wires it joins. */
        const val LEAST_DOT = 1.7
        const val CROSS_SIZE = 12192
    }
}

/** The size of a picture on a schematic. */
val Picture.size: Point
    get() {
        val pixels = pictureSize(content.array) ?: return Point.ZERO
        val scale = scale * UNITS_PER_INCH / PictureDensity.of(content.array).perInch
        return Point((pixels.x * scale).rounded(), (pixels.y * scale).rounded())
    }

private const val UNITS_PER_INCH = 254_000

private val Point.box: Box get() = Box(x, y, x, y)

/** The box that holds all that is drawn of [item], empty for a group. */
internal fun SchematicTexts.box(item: SchematicItem, place: SheetPlace, pens: Pens): Box = when (item) {
    is Symbol -> extent(PlacedSymbol(place, item))
    is Label -> fieldBoxes(item, place).fold(body(item, place)) { box, (_, field) -> box.merged(field) }
    is Line -> if (item.kind == Line.Kind.NOTE) {
        pens.of(item.graphic).box
    } else {
        Box.ofCorners(item.start, item.end).inflated(pens.of(item) / 2)
    }
    is Junction -> item.at.box.inflated(pens.radius(item))
    is NoConnect -> item.at.box.inflated(pens.cross + pens.style.lineWidth / 2)
    is BusEntry -> Box.ofCorners(item.at, item.end).inflated(pens.of(item) / 2 + 1)
    is Drawing -> pens.of(item.graphic).box
    is RuleArea -> pens.of(item.graphic).box
    is Picture -> Box.ofCenter(item.at, item.size.x.toLong(), item.size.y.toLong()).rotated(item.at, item.rotation)
    is Note -> extent(item, place)
    is TextBox -> item.box.box.inflated(pens.of(item.box.stroke) / 2)
    is TextTable -> item.cells.fold(Box.EMPTY) { box, cell -> box.merged(cell.box.box) }.inflated(pens.of(item.border) / 2)
    is Sheet -> item.pins.fold(frameWithFields(item, place)) { box, pin -> box.merged(extent(pin, pens.style, fonts)) }
    is Group -> Box.EMPTY
}

private fun SchematicTexts.frameWithFields(sheet: Sheet, on: SheetPlace): Box =
    extent(checkNotNull(symbols.schematic.hierarchy[on.path + sheet.id]) { "the sheet is not on this one" })

/** The line as a graphic, with its endings. */
internal val Line.graphic: Graphic
    get() = Graphic(Figure.Segment(start, end), stroke, startEnding = startEnding, endEnding = endEnding)
