package dittotrace.schematic.checks

import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.FramePage
import dittotrace.drawing.FramePart
import dittotrace.drawing.StyledText
import dittotrace.drawing.partsOn
import dittotrace.drawing.textBox
import dittotrace.expressions.TextUse
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.model.Uuid
import dittotrace.schematic.Field
import dittotrace.schematic.Label
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.LibraryTextBox
import dittotrace.schematic.Note
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextOwner

private const val VARIABLE = "\${"
private val WARNING_MARK = Regex("""(^|[^\\])\$\{ERC_WARNING\s*([^}]*)\}""")
private val ERROR_MARK = Regex("""(^|[^\\])\$\{ERC_ERROR\s*([^}]*)\}""")
private val UNRESOLVED = Regex("""(^|[^\\])\$\{[\s\S]*\}""")
private val NAMED = Regex("""\$\{([^{}]*)\}""")

/** The faults that a text itself says there are, as `${ERC_ERROR no fuse}`. */
private fun marksIn(text: String): List<Pair<Check, String>> {
    if (VARIABLE !in text) return emptyList()
    return listOf(Check.NOTED_WARNING to WARNING_MARK, Check.NOTED_ERROR to ERROR_MARK).flatMap { (check, mark) ->
        mark.findAll(text).map { check to it.groupValues[2] }
    }
}

/** Checks the texts on a sheet: for faults that they tell of, and for variables that stand for nothing. */
internal fun SheetScope.checkTexts() {
    if (listOf(Check.NOTED_WARNING, Check.NOTED_ERROR, Check.UNRESOLVED_VARIABLE).none(findings::isOn)) return
    file.items.forEach { _, item ->
        when (item) {
            is Symbol -> {
                val symbol = PlacedSymbol(place, item)
                checkFields(item, item.fields) { design.fieldText(symbol, it, TextUse.CHECKED) }
                design.symbols.drawn(symbol)?.let { checkLibraryTexts(item, it) }
            }
            is Label -> {
                val owner = TextOwner.OfLabel(place, item)
                checkFields(item, item.fields) { design.texts.shown(it.text, owner, TextUse.CHECKED) }
            }
            is Sheet -> checkSheetTexts(item)
            is Note -> checkNote(item.id, item.at, item.content)
            is TextBox -> checkNote(item.id, item.box.start, item.box.content)
            else -> Unit
        }
    }
}

private fun SheetScope.checkFields(owner: SchematicItem, fields: List<Field>, shown: (Field) -> String) {
    for (field in fields) check(owner.id, field.at, field.text) { withSurroundings(shown(field)) to field.at }
}

private fun SheetScope.checkSheetTexts(sheet: Sheet) {
    val inside = design.schematic.hierarchy[place.path + sheet.id]
    checkFields(sheet, sheet.fields) { design.texts.shown(it.text, TextOwner.OfSheet(inside ?: place), TextUse.CHECKED) }
    if (inside == null) return
    for (pin in sheet.pins) {
        check(pin.id, pin.at, pin.name, hasMarks = false) {
            design.texts.shown(pin.name, TextOwner.OfSheetPin(inside, pin), TextUse.CHECKED) to pin.at
        }
    }
}

private fun SheetScope.checkNote(id: Uuid, at: Point, content: StyledText) =
    check(id, at, content.text) { design.texts.shown(content.text, TextOwner.OfSheet(place), TextUse.CHECKED) to at }

private fun SheetScope.checkLibraryTexts(symbol: Symbol, drawn: LibrarySymbol) {
    for (item in drawn.items) {
        val (content, at) = when (item) {
            is LibraryText -> item.content to item.at
            is LibraryTextBox -> item.box.content to item.box.start
            else -> continue
        }
        check(symbol.id, at, content.text) {
            val shown = withSurroundings(design.texts.shownOn(drawn, content.text, place, TextUse.CHECKED))
            val middle = when (item) {
                is LibraryTextBox -> item.box.box.center
                else -> textBox(shown, at, content.format).rotated(at, content.format.angle).center
            }
            shown to symbol.placed(middle)
        }
    }
}

private fun SheetScope.check(id: Uuid, at: Point, raw: String, hasMarks: Boolean = true, shown: () -> Pair<String, Point>) {
    if (VARIABLE !in raw) return
    val marks = if (hasMarks) marksIn(raw) else emptyList()
    for ((check, text) in marks) report(check, at, listOf(id), Placed.FIRST, text)
    if (marks.isNotEmpty()) return
    val (text, place) = shown()
    if (UNRESOLVED.containsMatchIn(text)) report(Check.UNRESOLVED_VARIABLE, place, listOf(id), Placed.FIRST)
}

/** [text] with the variables filled in that only the program around the kernel knows. */
private fun SheetScope.withSurroundings(text: String): String {
    val libraries = design.libraries
    if (libraries == null || VARIABLE !in text) return text
    return NAMED.replace(text) { libraries.variable(it.groupValues[1]) ?: it.value }
}

/** Checks the texts of the drawing sheet around a sheet. */
internal fun SheetScope.checkFrame(frame: DrawingSheet) {
    val page = FramePage(file.paper, place.number == 1, UNITS_PER_MILLIMETRE)
    val parts = frame.partsOn(page) { design.texts.onFrame(it, place, PROGRAM, TextUse.CHECKED) }
    for (part in parts) {
        val shape = part.shape as? FramePart.Shape.Text ?: continue
        val marks = marksIn(shape.text)
        for ((check, text) in marks) report(check, shape.at, emptyList(), text = "$text (in drawing sheet)")
        if (marks.isEmpty() && UNRESOLVED.containsMatchIn(shape.text)) {
            report(Check.UNRESOLVED_VARIABLE, shape.at, emptyList(), text = "Unresolved text variable in drawing sheet")
        }
    }
}

private const val UNITS_PER_MILLIMETRE = 10000.0
private const val PROGRAM = "dittoTRACE"

/** Whether a text of the file asks for something that may be on another sheet, as `${U1:VALUE}` does. */
internal fun SheetFile.readsOtherSheets(): Boolean {
    fun isElsewhere(text: String) = VARIABLE in text && ':' in text
    fun areElsewhere(fields: List<Field>) = fields.any { isElsewhere(it.name) }
    return items.items.any { item ->
        when (item) {
            is Symbol -> areElsewhere(item.fields)
            is Label -> isElsewhere(item.text) || areElsewhere(item.fields)
            is Sheet -> areElsewhere(item.fields) || item.pins.any { isElsewhere(it.name) }
            is Note -> isElsewhere(item.content.text)
            is TextBox -> isElsewhere(item.box.content.text)
            else -> false
        }
    } || symbols.values.any { symbol ->
        symbol.items.any {
            (it is LibraryText && isElsewhere(it.content.text)) || (it is LibraryTextBox && isElsewhere(it.box.content.text))
        }
    }
}
