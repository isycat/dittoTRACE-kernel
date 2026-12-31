package dittotrace.schematic.files

import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.files.color
import dittotrace.files.effects
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.int
import dittotrace.files.lineEnding
import dittotrace.files.properties
import dittotrace.files.quotedBase64
import dittotrace.files.stroke
import dittotrace.files.text
import dittotrace.geometry.Angle
import dittotrace.schematic.Attributes
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Note
import dittotrace.schematic.Passthrough
import dittotrace.schematic.Picture
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Spin
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextTable
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

private val SHAPE_NAMES = LABEL_SHAPES.entries.associate { (word, shape) -> shape to word.spelling }

private val SIDE_ANGLES = SIDES.entries.associate { (angle, side) -> side to angle }

/** The kinds of items in the order in which KiCad writes them, one after the other. */
private enum class KindOrder {
    DRAWING,
    NOTE,
    TEXT_BOX,
    JUNCTION,
    NO_CONNECT,
    WIRE_ENTRY,
    BUS_ENTRY,
    LINE,
    PICTURE,
    TABLE,
    LOCAL_LABEL,
    GLOBAL_LABEL,
    HIERARCHICAL_LABEL,
    RULE_AREA,
    DIRECTIVE,
    SYMBOL,
    GROUP,
    SHEET,
}

/** The place of an item in a file among those of other kinds. */
internal fun orderOf(item: SchematicItem): Int = when (item) {
    is Drawing -> KindOrder.DRAWING
    is Note -> KindOrder.NOTE
    is TextBox -> KindOrder.TEXT_BOX
    is Junction -> KindOrder.JUNCTION
    is NoConnect -> KindOrder.NO_CONNECT
    is BusEntry -> if (item.joinsBuses) KindOrder.BUS_ENTRY else KindOrder.WIRE_ENTRY
    is Line -> KindOrder.LINE
    is Picture -> KindOrder.PICTURE
    is TextTable -> KindOrder.TABLE
    is Label -> when (item.kind) {
        Label.Kind.LOCAL -> KindOrder.LOCAL_LABEL
        Label.Kind.GLOBAL -> KindOrder.GLOBAL_LABEL
        Label.Kind.HIERARCHICAL -> KindOrder.HIERARCHICAL_LABEL
        Label.Kind.DIRECTIVE -> KindOrder.DIRECTIVE
    }
    is RuleArea -> KindOrder.RULE_AREA
    is Symbol -> KindOrder.SYMBOL
    is Group -> KindOrder.GROUP
    is Sheet -> KindOrder.SHEET
}.ordinal

internal fun SyntaxWriter.item(item: SchematicItem) {
    when (item) {
        is Junction -> junction(item)
        is NoConnect -> list("no_connect") {
            place("at", item.at)
            identity(item)
        }
        is BusEntry -> busEntry(item)
        is Line -> line(item)
        is Drawing -> ShapeWriter(this, isUpsideDown = false).write(item.graphic, false, item.id, item.isLocked, item.properties)
        is RuleArea -> ruleArea(item)
        is Picture -> picture(item)
        is Note -> note(item)
        is TextBox -> textBox(item)
        is TextTable -> table(item)
        is Label -> label(item)
        is Symbol -> symbol(item)
        is Group -> group(item)
        is Sheet -> sheet(item)
    }
}

/** Writes the end that every item has. */
private fun SyntaxWriter.identity(item: SchematicItem) {
    id(item.id)
    if (item.isLocked) flag("locked", true)
    properties(item.properties)
}

private fun SyntaxWriter.junction(item: Junction) = list("junction") {
    place("at", item.at)
    list("diameter") { units(item.diameter, PLACES) }
    color(item.color)
    identity(item)
}

private fun SyntaxWriter.busEntry(item: BusEntry) {
    if (item.joinsBuses) return line(Line(item.id, Line.Kind.BUS, item.at, item.end))
    list("bus_entry") {
        place("at", item.at)
        place("size", item.size)
        stroke(item.stroke, PLACES)
        identity(item)
    }
}

private fun SyntaxWriter.line(item: Line) {
    val name = when (item.kind) {
        Line.Kind.WIRE -> "wire"
        Line.Kind.BUS -> "bus"
        Line.Kind.NOTE -> "polyline"
    }
    list(name) {
        list("pts") {
            place("xy", item.start)
            place("xy", item.end)
        }
        stroke(item.stroke, PLACES)
        if (item.kind == Line.Kind.NOTE) {
            lineEnding("start_shape", item.startEnding, PLACES)
            lineEnding("end_shape", item.endEnding, PLACES)
        }
        identity(item)
    }
}

private fun SyntaxWriter.attributes(attributes: Attributes, hasPositions: Boolean = false) {
    flag("exclude_from_sim", attributes.isExcludedFromSimulation)
    flag("in_bom", !attributes.isExcludedFromParts)
    flag("on_board", !attributes.isExcludedFromBoard)
    if (hasPositions) flag("in_pos_files", !attributes.isExcludedFromPositions)
    flag("dnp", attributes.isNotFitted)
}

private fun SyntaxWriter.ruleArea(item: RuleArea) = list("rule_area") {
    if (item.isLocked) flag("locked", true)
    attributes(item.attributes)
    val varied = item.instances.map { instance ->
        instance.copy(variants = instance.variants.filterValues { it.differsFrom(item.attributes) })
    }
        .filter { it.variants.isNotEmpty() }
    instances(varied.sortedBy { it.path }, { it.path }, { it.project }) { variants(it.variants, item.attributes) }
    ShapeWriter(this, isUpsideDown = false, isArea = true).write(item.graphic, false, item.id, item.isLocked, emptyMap())
    properties(item.properties)
}

private fun SyntaxWriter.picture(item: Picture) = list("image") {
    place("at", item.at)
    if (item.rotation != Angle.ZERO) list("rotate") { tenDigits(item.rotation.degrees) }
    if (item.scale != 1.0) list("scale") { sixDigits(item.scale) }
    if (item.opacity < 1.0) list("opacity") { sixDigits(item.opacity) }
    id(item.id)
    if (item.isLocked) flag("locked", true)
    list("data") { quotedBase64(item.content.array) }
    properties(item.properties)
}

private fun SyntaxWriter.note(item: Note) = list("text") {
    string(item.content.text)
    flag("exclude_from_sim", item.isExcludedFromSimulation)
    place(item.at, item.content.format.angle)
    effects(item.content, PLACES)
    identity(item)
}

private fun SyntaxWriter.label(item: Label) {
    val name = when (item.kind) {
        Label.Kind.LOCAL -> "label"
        Label.Kind.DIRECTIVE -> "netclass_flag"
        Label.Kind.GLOBAL -> "global_label"
        Label.Kind.HIERARCHICAL -> "hierarchical_label"
    }
    list(name) {
        string(item.text)
        if (item.kind == Label.Kind.DIRECTIVE) list("length") { units(item.pinLength, PLACES) }
        if (item.kind != Label.Kind.LOCAL) list("shape") { word(SHAPE_NAMES.getValue(item.shape)) }
        val isBackwards = item.spin == Spin.LEFT || item.spin == Spin.BOTTOM
        val angle = item.content.format.angle
        place(item.at, if (isBackwards) angle + Angle.HALF else angle)
        if (item.fields.isNotEmpty() && item.areFieldsAutoplaced) flag("fields_autoplaced", true)
        effects(item.content, PLACES)
        id(item.id)
        if (item.isLocked) flag("locked", true)
        item.fields.forEach { field(it.withPlainName()) }
        properties(item.properties)
    }
}

private fun SyntaxWriter.textBox(item: TextBox) = list("text_box") {
    string(item.box.content.text)
    flag("exclude_from_sim", item.isExcludedFromSimulation)
    boxPlace(item.box, isUpsideDown = false)
    boxLook(item.box, item.box.stroke)
    identity(item)
}

private fun SyntaxWriter.table(item: TextTable) = list("table") {
    list("column_count") { int(item.columnCount) }
    list("border") {
        flag("external", item.hasBorder)
        flag("header", item.hasHeaderLine)
        if (item.hasBorder || item.hasHeaderLine) stroke(item.border, PLACES)
    }
    list("separators") {
        flag("rows", item.hasRowLines)
        flag("cols", item.hasColumnLines)
        if (item.hasRowLines || item.hasColumnLines) stroke(item.separators, PLACES)
    }
    list("column_widths") { item.columnWidths.forEach { units(it, PLACES) } }
    list("row_heights") { item.rowHeights.forEach { units(it, PLACES) } }
    id(item.id)
    if (item.isLocked) flag("locked", true)
    list("cells") {
        for (cell in item.cells) {
            list("table_cell") {
                string(cell.box.content.text)
                flag("exclude_from_sim", cell.isExcludedFromSimulation)
                boxPlace(cell.box, isUpsideDown = false)
                list("span") {
                    int(cell.columnSpan)
                    int(cell.rowSpan)
                }
                boxLook(cell.box, null)
                id(cell.id)
                if (cell.isLocked) flag("locked", true)
                properties(cell.properties)
            }
        }
    }
    properties(item.properties)
}

private fun SyntaxWriter.symbol(item: Symbol) = list("symbol") {
    item.localName?.let { text("lib_name", it) }
    text("lib_id", item.source.toString())
    place(item.at, Angle(QUARTER * item.orientation.quarters))
    if (item.orientation.isMirrored) list("mirror") { word(if (item.orientation.isMirroredSideways) "y" else "x") }
    list("unit") { int(item.unit) }
    list("body_style") { int(item.bodyStyle) }
    attributes(item.attributes, hasPositions = true)
    pinMapChoice(item.pinMap)
    if (item.passthrough != Passthrough.DEFAULT) list("passthrough") { word(item.passthrough.name.lowercase()) }
    if (item.isLocked) flag("locked", true)
    if (item.areFieldsAutoplaced) flag("fields_autoplaced", true)
    id(item.id)
    item.fields.forEach { field(it) }
    for (pin in item.pins) {
        list("pin") {
            string(pin.number)
            id(pin.id)
            properties(pin.properties)
            if (pin.alternate.isNotEmpty()) text("alternate", pin.alternate)
        }
    }
    instances(item.instances.sortedBy { it.path }, { it.path }, { it.project }) {
        text("reference", it.reference)
        list("unit") { int(it.unit) }
        variants(it.variants, item.attributes)
    }
    properties(item.properties)
}

private fun SyntaxWriter.sheet(item: Sheet) = list("sheet") {
    place("at", item.at)
    place("size", item.size)
    attributes(item.attributes)
    if (item.isLocked) flag("locked", true)
    if (item.areFieldsAutoplaced) flag("fields_autoplaced", true)
    stroke(Stroke(item.borderWidth, LineStyle.SOLID, item.borderColor), PLACES)
    list("fill") { color(item.background) }
    id(item.id)
    for (field in item.fields) if (field.kind != FieldKind.REFERENCE_SUFFIX || field.text.isNotEmpty()) field(field)
    for (pin in item.pins) {
        list("pin") {
            string(pin.name)
            word(SHAPE_NAMES.getValue(pin.shape))
            place(pin.at, Angle(SIDE_ANGLES.getValue(pin.side)))
            id(pin.id)
            effects(pin.content, PLACES)
            properties(pin.properties)
        }
    }
    instances(item.instances, { it.path }, { it.project }) {
        text("page", it.page)
        variants(it.variants, item.attributes)
    }
    properties(item.properties)
}

private fun SyntaxWriter.group(item: Group) {
    if (item.members.isEmpty()) return
    list("group") {
        string(item.name)
        id(item.id)
        if (item.isLocked) flag("locked", true)
        item.source?.let { text("lib_id", it.toString()) }
        list("members") { item.members.sorted().forEach { string(it.toString()) } }
        properties(item.properties)
    }
}

private const val QUARTER = 90.0
