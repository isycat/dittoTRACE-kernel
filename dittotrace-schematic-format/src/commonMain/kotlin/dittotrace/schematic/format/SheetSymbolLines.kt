package dittotrace.schematic.format

import dittotrace.drawing.Color
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.face
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.values
import dittotrace.geometry.Angle
import dittotrace.model.Uuid
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LabelShape
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetInstance
import dittotrace.schematic.SheetPin
import dittotrace.schematic.Spin
import dittotrace.schematic.withFieldsPlaced
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.id
import dittotrace.yaml.write

private const val PAGE = "page"
private const val FILE = "file"
private const val PINS = "pins"
private val SHEET_KINDS = listOf(FieldKind.SHEET_NAME, FieldKind.SHEET_FILE)
private val NAMED_KINDS = (SHEET_KINDS + FieldKind.REFERENCE_SUFFIX).associateBy { it.fixedName }

/** What a [format] says beyond the way that a text of this spin goes, which is upright or not at all where [isMiddle]. */
internal fun TextFormat.withoutSpin(isMiddle: Boolean): TextFormat {
    val usual = if (isMiddle) VerticalAlign.CENTER else VerticalAlign.BOTTOM
    val vertical = if (vertical == usual) VerticalAlign.CENTER else vertical
    return copy(angle = Angle.ZERO, horizontal = HorizontalAlign.CENTER, vertical = vertical)
}

/** The format of a text of this spin that says what [said] does. */
internal fun Spin.format(said: TextFormat, isMiddle: Boolean, isOdd: Boolean): TextFormat = applyTo(
    if (!isMiddle && !isOdd && said.vertical == VerticalAlign.CENTER) said.copy(vertical = VerticalAlign.BOTTOM) else said,
)

/** Writes a sheet that shows the file at [path] in the project. */
internal fun YamlWriter.sheet(sheet: Sheet, path: String, showings: List<Showing>, named: Set<Uuid>) {
    text("sheet", sheet.name)
    line("id") { id(sheet.id) }
    text(FILE, path)
    showings.firstOrNull()?.let { text(PAGE, it.name) }
    val values = LineValues(SheetForm)
    values[SheetForm.at] = sheet.at
    values[SheetForm.size] = sheet.size
    values.say(SheetForm.width, sheet.borderWidth, 0)
    values.say(SheetForm.color, sheet.borderColor, Color.UNSPECIFIED)
    values.say(SheetForm.fill, sheet.background, Color.UNSPECIFIED)
    values.say(SheetForm.isLocked, sheet.isLocked)
    line("at") { write(values) }
    attributes(sheet.attributes)
    val fields = sheet.fields.filterNot { it.kind == FieldKind.REFERENCE_SUFFIX && it.text.isEmpty() }
    fieldTexts(fields, emptyList()) { it.kind in SHEET_KINDS }
    if (sheet.areFieldsAutoplaced) flag(AUTO_TEXTS, true)
    val usual = sheet.usualFields()
    fieldPlaces(fields, sheet.at) { field -> usual.find { it.name == field.name } ?: unsaidField(field.name, field.kind) }
    list(PINS, sheet.pins.sortedWith(compareBy({ it.side }, { it.at }, { it.name }))) { pin -> item { pin(sheet, pin, named) } }
    showings(PAGE, showings, sheet.attributes)
    notes(sheet.properties)
}

/** The name and the file of a sheet at the middle of the page as they stand where nobody moved them. */
private fun Sheet.usualFields(): List<Field> {
    val plain = SHEET_KINDS.map { Field(it, it.fixedName.orEmpty(), StyledText("", USUAL_TEXT)) }
    return copy(fields = plain).withFieldsPlaced(DrawingStyle()).fields.map { it.copy(at = it.at - at) }
}

private fun YamlWriter.pin(sheet: Sheet, pin: SheetPin, named: Set<Uuid>) {
    text("pin", pin.name)
    val values = LineValues(SheetPinForm)
    values[SheetPinForm.at] = pin.at - sheet.at
    values[SheetPinForm.side] = pin.side
    values.say(SheetPinForm.shape, pin.shape, LabelShape.INPUT)
    SheetPinForm.look.set(values, pin.content.format.withoutSpin(isMiddle = true))
    values[SheetPinForm.id] = pin.id.takeIf { it in named }
    line("at") { write(values) }
    face(pin.content)
    notes(pin.properties)
}

/** Reads a sheet, of whose file [fileText] tells how the field on it calls that. */
internal fun YamlNode.sheet(ids: GivenIds, fileText: (String) -> String): Sheet {
    val entries = Entries(this)
    val name = entries.need("sheet").text()
    val id = entries.need("id").line().id()
    val file = fileText(entries.need(FILE).text())
    val page = entries.text(PAGE)
    val values = entries.need("at").values(LineValues(SheetForm))
    val attributes = entries.attributes()
    val plain = Sheet(
        id,
        checkNotNull(values[SheetForm.at]),
        values[SheetForm.size] ?: fail("The size of the sheet should be here, as 'size 25.4,12.7'"),
        emptyList(),
        attributes = attributes,
        borderWidth = values[SheetForm.width] ?: 0,
        borderColor = values[SheetForm.color] ?: Color.UNSPECIFIED,
        background = values[SheetForm.fill] ?: Color.UNSPECIFIED,
        areFieldsAutoplaced = entries.flag(AUTO_TEXTS),
        isLocked = SheetForm.isLocked in values,
    )
    // Which side is upright follows from the pins.
    val withPins = plain.copy(pins = entries.take(PINS)?.list { it.pin(plain, ids) }.orEmpty())
    val usual = withPins.usualFields()
    val texts = entries.take(FIELDS)?.map { it.text() }.orEmpty() + SHEET_KINDS.map { it.fixedName.orEmpty() }.zip(listOf(name, file))
    val fields =
        readFields(LinkedHashSet(SHEET_KINDS.mapNotNull { it.fixedName }) + texts.keys, texts, entries.take(TEXTS), plain.at) {
            usual.find { field -> field.name == it } ?: unsaidField(it, NAMED_KINDS[it] ?: FieldKind.USER)
        }
    val instances = entries.showings(PAGE, page, 1, attributes).map { SheetInstance(it.path, it.name, variants = it.variants) }
    return withPins.copy(fields = fields, instances = instances, properties = entries.notes()).also { entries.finish() }
}

private fun YamlNode.pin(sheet: Sheet, ids: GivenIds): SheetPin {
    val entries = Entries(this)
    val name = entries.need("pin").text()
    val values = entries.need("at").values(LineValues(SheetPinForm))
    val at = checkNotNull(values[SheetPinForm.at])
    val side = checkNotNull(values[SheetPinForm.side])
    val format = side.spin.format(SheetPinForm.look.format(values, entries.take("font")?.text()), isMiddle = true, isOdd = false)
    val id = values[SheetPinForm.id] ?: IdMixer(IdMixer.Kind.SHEET_PIN).add(sheet.id).add(side.ordinal).add(at).add(name).id()
    return SheetPin(
        ids.unique(id),
        StyledText(name, format, entries.text("link")),
        at + sheet.at,
        side,
        values[SheetPinForm.shape] ?: LabelShape.INPUT,
        entries.notes(),
    ).also { entries.finish() }
}
