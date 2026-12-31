package dittotrace.schematic.files

import dittotrace.drawing.StyledText
import dittotrace.files.effects
import dittotrace.files.embeddedFiles
import dittotrace.files.flag
import dittotrace.files.int
import dittotrace.files.properties
import dittotrace.files.text
import dittotrace.model.EscapeFor
import dittotrace.model.escaped
import dittotrace.schematic.BodyStyles
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryItem
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.LibraryTextBox
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

/** Writes [symbol] as [name], or as its own name where a library is written. */
internal fun SyntaxWriter.symbol(symbol: LibrarySymbol, name: String = symbol.name, withFileContent: Boolean = true): Unit =
    list("symbol") {
        string(name)
        symbol.parent?.let { text("extends", it) } ?: symbolLook(symbol)
        symbol.fields.forEach { libraryField(it) }
        if (symbol.parent == null && symbol.hasLockedUnits) libraryField(hidingField("ki_locked", "", isVisible = true))
        if (symbol.keywords.isNotEmpty()) libraryField(hidingField("ki_keywords", symbol.keywords))
        if (symbol.footprintFilters.isNotEmpty()) {
            libraryField(hidingField("ki_fp_filters", symbol.footprintFilters.joinToString(" ") { escaped(it, EscapeFor.NO_SPACE) }))
        }
        pinMaps(symbol.footprints, symbol.pinMaps)
        if (symbol.parent == null) units(symbol, name.substringAfter(':'))
        flag("embedded_fonts", symbol.files.hasFonts)
        embeddedFiles(symbol.files.files, withFileContent)
    }

/** A field that KiCad keeps something else of the symbol in. */
private fun hidingField(name: String, text: String, isVisible: Boolean = false) =
    Field(FieldKind.USER, name, StyledText(text, PLAIN_TEXT), isVisible = isVisible)

private fun SyntaxWriter.symbolLook(symbol: LibrarySymbol) {
    symbol.power?.let { list("power") { word(it.name.lowercase()) } }
    when (val styles = symbol.bodyStyles) {
        BodyStyles.One -> Unit
        BodyStyles.DeMorgan -> list("body_styles") { word("demorgan") }
        is BodyStyles.Named -> if (styles.count > 1) list("body_styles") { styles.names.forEach { string(it) } }
    }
    if (!symbol.showsPinNumbers) list("pin_numbers") { flag("hide", true) }
    val hasOffset = symbol.pinNameOffset != LibrarySymbol.DEFAULT_PIN_NAME_OFFSET
    if (hasOffset || !symbol.showsPinNames) {
        list("pin_names") {
            if (hasOffset) list("offset") { units(symbol.pinNameOffset, PLACES) }
            if (!symbol.showsPinNames) flag("hide", true)
        }
    }
    flag("exclude_from_sim", symbol.attributes.isExcludedFromSimulation)
    flag("in_bom", !symbol.attributes.isExcludedFromParts)
    flag("on_board", !symbol.attributes.isExcludedFromBoard)
    flag("in_pos_files", !symbol.attributes.isExcludedFromPositions)
    flag("duplicate_pin_numbers_are_jumpers", symbol.joinsPinsOfOneNumber)
    if (symbol.joinedPins.isNotEmpty()) {
        list("jumper_pin_groups") {
            for (group in symbol.joinedPins) list("") { group.sorted().forEach { string(it) } }
        }
    }
}

/** Writes a list for every unit in every body style, the empty ones too, and for what is in all of them. */
private fun SyntaxWriter.units(symbol: LibrarySymbol, name: String) {
    val items = symbol.items.groupBy { it.unit to it.bodyStyle }
    val every = (1..symbol.unitCount).flatMap { unit -> (1..symbol.bodyStyles.count).map { unit to it } }
    for (key in (every + items.keys).distinct().sortedWith(compareBy({ it.first }, { it.second }))) {
        val (unit, bodyStyle) = key
        list("symbol") {
            string("${name}_${unit}_$bodyStyle")
            symbol.unitNames[unit]?.let { text("unit_name", it) }
            items[key]?.forEach { libraryItem(it) }
        }
    }
}

private fun SyntaxWriter.libraryItem(item: LibraryItem) {
    when (item) {
        is LibraryGraphic -> ShapeWriter(this, isUpsideDown = true).write(item.graphic, item.isPrivate, null, false, item.properties)
        is LibraryPin -> pin(item)
        is LibraryText -> list("text") {
            if (item.isPrivate) word("private")
            string(item.content.text)
            list("at") {
                units(item.at.x, PLACES)
                units(-item.at.y, PLACES)
                int(item.content.format.angle.tenths)
            }
            effects(item.content, PLACES)
            properties(item.properties)
        }
        is LibraryTextBox -> list("text_box") {
            if (item.isPrivate) word("private")
            string(item.box.content.text)
            boxPlace(item.box, isUpsideDown = true)
            boxLook(item.box, item.box.stroke)
            properties(item.properties)
        }
    }
}
