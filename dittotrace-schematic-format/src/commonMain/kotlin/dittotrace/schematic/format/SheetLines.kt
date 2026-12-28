package dittotrace.schematic.format

import dittotrace.drawing.LineStyle
import dittotrace.drawing.TextFormat
import dittotrace.drawing.format.COLOR
import dittotrace.drawing.format.FigureKind
import dittotrace.drawing.format.FigureWords
import dittotrace.drawing.format.FillWords
import dittotrace.drawing.format.GraphicWords
import dittotrace.drawing.format.ItemForm
import dittotrace.drawing.format.MarginWords
import dittotrace.drawing.format.StrokeWords
import dittotrace.drawing.format.TableLinesForm
import dittotrace.drawing.format.TextWords
import dittotrace.drawing.format.Words
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.LabelShape
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetSide
import dittotrace.schematic.Spin
import dittotrace.schematic.SymbolOrientation
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** Places after the point of lengths on sheets, which are counted in tenths of a micrometre. */
internal const val PLACES = 4

/** How texts on sheets look where nothing is said. */
internal val USUAL_TEXT = TextFormat(Point(12_700, 12_700))

/** `0,-3.81 left hidden`: where a field stands, counted from what it is a field of, and how it looks. */
internal object FieldForm : Words() {
    val at = first("x,y", ValueKind.PLACE)
    val look = TextWords(this, USUAL_TEXT)
    val isHidden = flag("hidden")
    val isNameShown = flag("with-name")
    val staysPut = flag("stays")
    val isPrivate = flag("private")
}

/** `101.6,63.5 turned 90`: where a symbol is. */
internal object SymbolForm : Words() {
    val at = first("x,y", ValueKind.PLACE)
    val isTurned = word("turned", ValueKind.COUNT)
    val isMirrored = flag("mirrored")
    val isUpsideDown = flag("upside-down")
    val isLocked = flag("locked")

    fun set(values: LineValues, orientation: SymbolOrientation) {
        values.say(isTurned, orientation.quarters * QUARTER, 0)
        values.say(isMirrored, orientation.isMirroredSideways)
        values.say(isUpsideDown, orientation.isMirrored && !orientation.isMirroredSideways)
    }

    /** The orientation that is said; null where the angle is none that a symbol can have. */
    fun orientation(values: LineValues): SymbolOrientation? = SymbolOrientation.entries.find {
        it.quarters * QUARTER == (values[isTurned] ?: 0) && it.isMirroredSideways == (isMirrored in values) &&
            (it.isMirrored && !it.isMirroredSideways) == (isUpsideDown in values)
    }

    private const val QUARTER = 90
}

/** `0.1524 dashed 10,10 20,10 20,20`: wires or buses that lie end to end. */
internal object WireForm : Words(isRun = true) {
    val stroke = StrokeWords(this, LineStyle.DEFAULT)
    val isLocked = flag("locked")
    val id = word("id", ValueKind.ID)
}

internal object JunctionForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val diameter = length("size")
    val color = word("color", COLOR)
}

internal object NoConnectForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
}

/** `50.8,30.48 2.54,2.54`: where the end of a wire starts at a bus, and how far it goes. */
internal object BusEntryForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val size = first("x,y", ValueKind.PLACE)
    val stroke = StrokeWords(this, LineStyle.DEFAULT)
    val joinsBuses = flag("joins-buses")
}

/** `101.6,40.64 up`: the point that a label names, and the way its text goes from there. */
internal object LabelForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val spin = first(
        "left|right|up|down",
        ValueKind.choice(mapOf("left" to Spin.LEFT, "right" to Spin.RIGHT, "up" to Spin.UP, "down" to Spin.BOTTOM)),
    )
    val shape = word("shape", ValueKind.choice(LabelShape.entries))
    val length = length("length")
    val isMiddle = flag("middle")
    val look = TextWords(this, USUAL_TEXT)
}

/** `203.2,50.8 size 38.1,25.4`: where a sheet is on the one above it. */
internal object SheetForm : Words() {
    val at = first("x,y", ValueKind.PLACE)
    val size = word("size", ValueKind.PLACE)
    val width = length("width")
    val color = word("color", COLOR)
    val fill = word("fill", COLOR)
    val isLocked = flag("locked")
}

/** `0,7.62 left shape input`: where a pin is on the edge of its sheet, counted from the corner of that. */
internal object SheetPinForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val side = first("left|right|top|bottom", ValueKind.choice(SheetSide.entries))
    val shape = word("shape", ValueKind.choice(LabelShape.entries))
    val look = TextWords(this, USUAL_TEXT)
}

/** `rectangle 10,10 20,20 width 0.1`: something drawn on a sheet. */
internal class ShapeForm(kind: FigureKind) : ItemForm(kind.word) {
    val figure = FigureWords(this, kind)
    val graphic = GraphicWords(this, kind, LineStyle.DEFAULT)

    companion object {
        val ALL: Map<FigureKind, ShapeForm> = FigureKind.entries.associateWith { ShapeForm(it) }
    }
}

/** `10,20 left bottom`: a text of its own. */
internal object NoteForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val look = TextWords(this, USUAL_TEXT)
    val isNotSimulated = flag("no-simulation")
}

/** How a text in a box or in a cell of a table looks. */
internal object BoxForm : ItemForm() {
    val look = TextWords(this, USUAL_TEXT)
    val margins = MarginWords(this)
    val border = StrokeWords(this, LineStyle.DEFAULT, "border-")
    val fill = FillWords(this)
    val isNotSimulated = flag("no-simulation")
}

internal object PictureForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val scale = number("scale")
    val rotation = word("turned", ValueKind.ANGLE)
    val opacity = number("opacity")
}

internal object TableForm : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val isUpright = flag("upright")
}

internal val BORDER_FORM = TableLinesForm.border(LineStyle.DEFAULT)
internal val SEPARATOR_FORM = TableLinesForm.separators(LineStyle.DEFAULT)

/** Values of a [form] that say of [item] whether it is locked, and its id where it is [named]. */
internal fun valuesOf(item: SchematicItem, form: ItemForm, named: Set<Uuid>): LineValues = LineValues(form).also {
    it.say(form.isLocked, item.isLocked)
    it[form.id] = item.id.takeIf { id -> id in named }
}
