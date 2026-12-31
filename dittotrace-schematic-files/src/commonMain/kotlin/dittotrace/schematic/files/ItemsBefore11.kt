package dittotrace.schematic.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.PictureDensity
import dittotrace.files.Pieces
import dittotrace.geometry.Angle
import dittotrace.model.Uuid
import dittotrace.nets.BusGroup
import dittotrace.nets.BusVector
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Note
import dittotrace.schematic.Passthrough
import dittotrace.schematic.Picture
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.PlacedPin
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextTable
import dittotrace.schematic.Variant
import kotlin.random.Random

/**
 * Takes away what is new in KiCad 11 from the items of a sheet. [unstacked] gives the numbers of the pins that there are in place of
 * one, by the name the sheet has for the symbol and by the number of the pin; null where it is still there.
 */
internal class ItemsBefore11(private val lost: MutableSet<SheetLoss>, private val unstacked: (Pair<String, String>) -> List<String>?) {
    private val looks = LooksBefore11(lost)
    private val pieces = Pieces()

    /** What there is in place of [item]. Groups are left for [group], once all others are done. */
    fun item(item: SchematicItem): List<SchematicItem> {
        looks.noteless(item.properties)
        if (item is Group) return listOf(item)
        if (item.isLocked) lost += SheetLoss.LOCKS
        return when (item) {
            is Drawing -> drawing(item)
            is Line -> line(item)
            is Symbol -> listOf(symbol(item))
            is Sheet -> listOf(sheet(item))
            is Label -> listOf(label(item))
            is Picture -> listOf(picture(item))
            is RuleArea -> listOf(area(item))
            is TextTable -> listOf(table(item))
            is Note -> listOf(item.copy(content = looks.text(item.content), isLocked = false, properties = emptyMap()))
            is TextBox -> listOf(item.copy(box = looks.box(item.box), isLocked = false, properties = emptyMap()))
            is Junction -> listOf(item.copy(isLocked = false, properties = emptyMap()))
            is NoConnect -> listOf(item.copy(isLocked = false, properties = emptyMap()))
            is BusEntry -> listOf(item.copy(isLocked = false, properties = emptyMap()))
            is Group -> listOf(item)
        }
    }

    fun group(it: Group): Group = it.copy(members = pieces.of(it.members).toSet(), properties = emptyMap())

    private fun drawing(it: Drawing): List<SchematicItem> = drawings(it.id, looks.graphics(it.graphic))

    private fun drawings(id: Uuid, graphics: List<Graphic>): List<SchematicItem> {
        val random = Random(id.high xor id.low)
        val drawings = graphics.mapIndexed { i, graphic -> drawn(if (i == 0) id else Uuid.random(random), graphic) }
        if (drawings.size != 1) pieces.put(id, drawings.map { it.id })
        return drawings
    }

    /** On sheets, straight lines are not shapes, and what is filled as its outline has the colour of that. */
    private fun drawn(id: Uuid, graphic: Graphic): SchematicItem {
        val figure = graphic.figure
        val isStraight = figure is Figure.Polygon && !figure.line.isClosed && figure.line.size == 2
        return when {
            isStraight -> Line(id, Line.Kind.NOTE, figure.line[0], figure.line[1], graphic.stroke)
            figure is Figure.Segment -> Line(id, Line.Kind.NOTE, figure.start, figure.end, graphic.stroke)
            graphic.fill.kind == Fill.Kind.OUTLINE -> Drawing(id, graphic.copy(fill = Fill(Fill.Kind.COLOR, graphic.stroke.color)))
            else -> Drawing(id, graphic)
        }
    }

    private fun line(it: Line): List<SchematicItem> {
        if (it.startEnding == LineEnding.NONE && it.endEnding == LineEnding.NONE) {
            return listOf(it.copy(isLocked = false, properties = emptyMap()))
        }
        return drawings(
            it.id,
            looks.graphics(Graphic(Figure.Segment(it.start, it.end), it.stroke, Fill.NONE, it.startEnding, it.endEnding)),
        )
    }

    private fun symbol(it: Symbol): Symbol {
        if (it.pinMap != PinMapChoice.DEFAULT) lost += SheetLoss.PIN_MAPS
        if (it.passthrough != Passthrough.DEFAULT) lost += SheetLoss.PASSTHROUGH
        return it.copy(
            pinMap = PinMapChoice.DEFAULT,
            passthrough = Passthrough.DEFAULT,
            fields = it.fields.map(looks::field),
            pins = it.pins.flatMap { pin -> pins(it, pin) },
            instances = it.instances.map { instance -> instance.copy(variants = instance.variants.mapValues { (_, own) -> variant(own) }) },
            isLocked = false,
            properties = emptyMap(),
        )
    }

    private fun pins(symbol: Symbol, pin: PlacedPin): List<PlacedPin> {
        looks.noteless(pin.properties)
        val numbers = unstacked(symbol.libraryName to pin.number) ?: return listOf(pin.copy(properties = emptyMap()))
        val random = Random(pin.id.high xor pin.id.low)
        return numbers.mapIndexed { i, number -> PlacedPin(number, if (i == 0) pin.id else Uuid.random(random)) }
    }

    private fun variant(it: Variant): Variant {
        if (it.symbol != null) lost += SheetLoss.VARIANT_SYMBOLS
        if (it.pinMap != PinMapChoice.DEFAULT) lost += SheetLoss.PIN_MAPS
        return it.copy(symbol = null, pinMap = PinMapChoice.DEFAULT)
    }

    private fun sheet(it: Sheet) =
        it.copy(fields = it.fields.map(looks::field), pins = it.pins.map(::pin), isLocked = false, properties = emptyMap())

    private fun pin(it: SheetPin): SheetPin {
        looks.noteless(it.properties)
        checkBus(it.content.text)
        return it.copy(content = looks.text(it.content), properties = emptyMap())
    }

    private fun label(it: Label): Label {
        checkBus(it.text)
        return it.copy(
            content = looks.text(it.content),
            fields = it.fields.map(looks::field),
            isLocked = false,
            properties = emptyMap(),
        )
    }

    private fun checkBus(name: String) {
        if (hasLeadingZeros(name)) lost += SheetLoss.BUS_ZEROS
    }

    private fun hasLeadingZeros(name: String): Boolean = BusVector.parse(name)?.hasLeadingZeros
        ?: BusGroup.parse(name)?.members?.any(::hasLeadingZeros)
        ?: false

    private fun picture(it: Picture): Picture {
        if (it.rotation != Angle.ZERO || it.opacity < 1.0) lost += SheetLoss.PICTURE_LOOK
        val density = PictureDensity.of(it.content.array)
        return Picture(it.id, it.at, it.content, it.scale / density.factor)
    }

    private fun area(it: RuleArea): RuleArea {
        if (it.instances.any { instance -> instance.variants.values.any { own -> own.differsFrom(it.attributes) } }) {
            lost += SheetLoss.AREA_VARIANTS
        }
        return it.copy(graphic = looks.graphics(it.graphic).first(), instances = emptyList(), isLocked = false, properties = emptyMap())
    }

    private fun table(it: TextTable) = it.copy(
        cells = it.cells.map { cell ->
            looks.noteless(cell.properties)
            cell.copy(box = looks.box(cell.box), isLocked = false, properties = emptyMap())
        },
        isLocked = false,
        properties = emptyMap(),
    )
}
