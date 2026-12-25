package dittotrace.schematic.files

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineEnding
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.VerticalAlign
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.currentName
import dittotrace.files.double
import dittotrace.files.flagOrBare
import dittotrace.files.int
import dittotrace.files.lineEnding
import dittotrace.files.lists
import dittotrace.files.oneOf
import dittotrace.files.onlyAngle
import dittotrace.files.onlyBase64
import dittotrace.files.onlyColor
import dittotrace.files.onlyFlag
import dittotrace.files.onlyId
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.onlyText
import dittotrace.files.open
import dittotrace.files.point
import dittotrace.files.property
import dittotrace.files.restOfLists
import dittotrace.files.stroke
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.keptUpright
import dittotrace.geometry.toList
import dittotrace.model.Bytes
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.text
import dittotrace.schematic.AreaInstance
import dittotrace.schematic.Attributes
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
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
import dittotrace.schematic.SheetInstance
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TableCell
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextTable
import dittotrace.schematic.Variant
import dittotrace.schematic.find
import dittotrace.schematic.fixedFirst
import dittotrace.syntax.Token
import dittotrace.syntax.int

internal val LABEL_SHAPES = mapOf(
    Word.INPUT to LabelShape.INPUT,
    Word.OUTPUT to LabelShape.OUTPUT,
    Word.BIDIRECTIONAL to LabelShape.BIDIRECTIONAL,
    Word.TRI_STATE to LabelShape.TRI_STATE,
    Word.PASSIVE to LabelShape.PASSIVE,
    Word.DOT to LabelShape.DOT,
    Word.ROUND to LabelShape.ROUND,
    Word.DIAMOND to LabelShape.DIAMOND,
    Word.RECTANGLE to LabelShape.RECTANGLE,
)

private val PIN_SHAPES = LABEL_SHAPES.filterValues { it <= LabelShape.PASSIVE }

internal val SIDES = mapOf(0.0 to SheetSide.RIGHT, 90.0 to SheetSide.TOP, 180.0 to SheetSide.LEFT, 270.0 to SheetSide.BOTTOM)

private val PASSTHROUGHS = Passthrough.entries.associateBy { it.name }

/** Reads one item of a sheet: the list whose first word was read last. */
internal class ItemReader(private val reader: KicadReader) {
    private var id: Uuid? = null
    private var isLocked = false
    private val properties = mutableMapOf<String, String>()

    /** The id, or a new one where the file gives none. */
    private val itemId: Uuid get() = id ?: Uuid.random()

    /** Null where [word] starts no item. */
    fun read(word: Word): SchematicItem? = when (word) {
        Word.SYMBOL -> symbol()
        Word.SHEET -> sheet()
        Word.IMAGE -> picture()
        Word.JUNCTION -> junction()
        Word.NO_CONNECT -> noConnect()
        Word.BUS_ENTRY -> busEntry()
        Word.WIRE -> line(Line.Kind.WIRE)
        Word.BUS -> line(Line.Kind.BUS)
        Word.RULE_AREA -> ruleArea()
        Word.TEXT -> note()
        Word.LABEL -> label(Label.Kind.LOCAL)
        Word.GLOBAL_LABEL -> label(Label.Kind.GLOBAL)
        Word.HIERARCHICAL_LABEL -> label(Label.Kind.HIERARCHICAL)
        Word.DIRECTIVE_LABEL, Word.NETCLASS_FLAG -> label(Label.Kind.DIRECTIVE)
        Word.TEXT_BOX -> textBox()
        Word.TABLE -> table()
        in SHAPE_WORDS -> shape(word)
        else -> null
    }

    /** Reads the lists of an item, passing on those that not every item has. */
    private inline fun parts(read: (Word) -> Unit) = reader.lists { part(it, read) }

    private inline fun part(word: Word, read: (Word) -> Unit) = when (word) {
        Word.UUID -> id = reader.onlyId()
        Word.LOCKED -> isLocked = reader.onlyFlag()
        Word.CUSTOM_PROPERTY -> reader.property(properties)
        else -> read(word)
    }

    private fun junction(): Junction {
        var at = Point.ZERO
        var diameter = 0
        var color = Color.UNSPECIFIED
        parts {
            when (it) {
                Word.AT -> at = reader.onlyPoint()
                Word.DIAMETER -> diameter = reader.onlyLength()
                Word.COLOR -> color = reader.onlyColor()
                else -> reader.unexpected()
            }
        }
        return Junction(itemId, at, diameter, color, isLocked, properties)
    }

    private fun noConnect(): NoConnect {
        var at = Point.ZERO
        parts { if (it == Word.AT) at = reader.onlyPoint() else reader.unexpected() }
        return NoConnect(itemId, at, isLocked, properties)
    }

    private fun busEntry(): BusEntry {
        var at = Point.ZERO
        var size = Point(ENTRY_SIZE, ENTRY_SIZE)
        var stroke = PLAIN_STROKE
        parts {
            when (it) {
                Word.AT -> at = reader.onlyPoint()
                Word.SIZE -> size = reader.onlyPoint()
                Word.STROKE -> stroke = reader.stroke(PLAIN_STROKE)
                else -> reader.unexpected()
            }
        }
        return BusEntry(itemId, at, size, stroke, isLocked = isLocked, properties = properties)
    }

    private fun line(kind: Line.Kind): Line {
        var start = Point.ZERO
        var end = Point.ZERO
        var stroke = Stroke()
        var startEnding = LineEnding.NONE
        var endEnding = LineEnding.NONE
        parts {
            when (it) {
                Word.PTS -> {
                    reader.open(Word.XY)
                    start = reader.onlyPoint()
                    reader.open(Word.XY)
                    end = reader.onlyPoint()
                    reader.close()
                }
                Word.STROKE -> stroke = reader.stroke(PLAIN_STROKE)
                Word.START_SHAPE -> startEnding = reader.lineEnding()
                Word.END_SHAPE -> endEnding = reader.lineEnding()
                else -> reader.unexpected()
            }
        }
        return Line(itemId, kind, start, end, stroke, startEnding, endEnding, isLocked, properties)
    }

    /** A line of two points is a [Line], as the ends of one can be moved and joined. */
    private fun shape(word: Word): SchematicItem {
        val shape = ShapeReader(reader, word, isUpsideDown = false).read()
        if (word == Word.POLYLINE) shape.dashOldLines()
        val graphic = shape.sheetGraphic()
        val points = (graphic.figure as? Figure.Polygon)?.line
        val id = shape.id ?: Uuid.random()
        val isLine = word == Word.POLYLINE && points != null && points.size <= 2
        if (!isLine) return Drawing(id, graphic, shape.isLocked, shape.properties)
        if (points.size < 2) reader.fail("a line has two points or more")
        val (start, end) = points.points.toList()
        val line = Line(id, Line.Kind.NOTE, start, end, graphic.stroke, graphic.startEnding, graphic.endEnding)
        return line.copy(isLocked = shape.isLocked, properties = shape.properties)
    }

    private fun ruleArea(): RuleArea {
        var outline: ShapeReader? = null
        var attributes = Attributes.NONE
        val instances = mutableListOf<AreaInstance>()
        parts { word ->
            when (word) {
                Word.POLYLINE -> outline = ShapeReader(reader, word, isUpsideDown = false).read().also { it.dashOldLines() }
                Word.INSTANCES -> reader.instances { project, path ->
                    val variants = linkedMapOf<String, Variant>()
                    reader.lists { if (it == Word.VARIANT) reader.variant(attributes, variants, false) else reader.unexpected() }
                    instances += AreaInstance(path, project, variants)
                }
                else -> attributes = reader.attribute(word, attributes) ?: reader.unexpected()
            }
        }
        val shape = outline ?: reader.fail("a rule area has an outline")
        val graphic = shape.sheetGraphic()
        val line = (graphic.figure as Figure.Polygon).line
        val closed = graphic.copy(figure = Figure.Polygon(Polyline(line.points, closed = true)))
        return RuleArea(shape.id ?: itemId, closed, attributes, instances, isLocked, properties)
    }

    private fun picture(): Picture {
        var at = Point.ZERO
        var scale = 1.0
        var rotation = Angle.ZERO
        var opacity = 1.0
        var content = ByteArray(0)
        parts {
            when (it) {
                Word.AT -> at = reader.onlyPoint()
                Word.ROTATE -> rotation = reader.onlyAngle()
                Word.OPACITY -> opacity = reader.double().also { reader.close() }
                Word.SCALE -> {
                    scale = reader.double().let { read -> if (read.isFinite() && read > 0) read else 1.0 }
                    reader.close()
                }
                Word.DATA -> content = reader.onlyBase64()
                else -> reader.unexpected()
            }
        }
        if (reader.version < Versions.PICTURE_DENSITY_EXACT) {
            val density = PictureDensity.of(content)
            val old = if (reader.version < Versions.PICTURES_AT_THEIR_DENSITY) PictureDensity.PLAIN else density.perInchOfWholePixels
            if (old != density.perInch) scale = scale * density.perInch / old
        }
        return Picture(itemId, at, Bytes(content), scale, rotation, opacity, isLocked, properties)
    }

    private fun note(): Note {
        var content = StyledText(reader.text(), PLAIN_TEXT.copy(horizontal = HorizontalAlign.LEFT, vertical = VerticalAlign.BOTTOM))
        var at = Point.ZERO
        var isExcluded = false
        parts {
            when (it) {
                Word.AT -> reader.placeAndAngle { place, angle ->
                    at = place
                    content = content.copy(format = content.format.copy(angle = angle.keptUpright()))
                }
                Word.EXCLUDE_FROM_SIM -> isExcluded = reader.onlyFlag()
                Word.FIELDS_AUTOPLACED -> reader.flagOrBare()
                Word.EFFECTS -> content = reader.schematicEffects(content, areOverbarsOld = true).first
                else -> reader.unexpected()
            }
        }
        return Note(itemId, content, at, isExcluded, isLocked, properties)
    }

    private fun label(kind: Label.Kind): Label {
        val isCentred = kind == Label.Kind.GLOBAL || kind == Label.Kind.HIERARCHICAL
        val vertical = if (isCentred) VerticalAlign.CENTER else VerticalAlign.BOTTOM
        var label = Label(
            Uuid.NIL,
            kind,
            StyledText(reader.text(), PLAIN_TEXT.copy(horizontal = HorizontalAlign.LEFT, vertical = vertical)),
            Point.ZERO,
        )
        val fields = mutableListOf<Field>()
        if (kind == Label.Kind.GLOBAL) fields += references()
        parts {
            label = when (it) {
                Word.AT -> {
                    val at = reader.point()
                    val angle = reader.onlyAngle().keptUpright()
                    label.copy(at = at, content = label.content.copy(format = label.content.format.copy(angle = angle)))
                }
                Word.SHAPE -> if (kind == Label.Kind.LOCAL) {
                    reader.unexpected()
                } else {
                    label.copy(shape = reader.oneOf(LABEL_SHAPES).also { reader.close() })
                }
                Word.LENGTH -> if (kind == Label.Kind.DIRECTIVE) label.copy(pinLength = reader.onlyLength()) else reader.unexpected()
                Word.FIELDS_AUTOPLACED -> label.copy(areFieldsAutoplaced = reader.flagOrBare())
                Word.EFFECTS -> label.copy(content = reader.schematicEffects(label.content, areOverbarsOld = true).first)
                Word.IREF -> label.also { fields[0] = fields[0].copy(at = reader.onlyPoint(), isVisible = true) }
                Word.PROPERTY -> label.also { labelField(kind, fields) }
                else -> reader.unexpected()
            }
        }
        return label.copy(
            id = itemId,
            fields = fields,
            areFieldsAutoplaced = label.areFieldsAutoplaced || fields.isEmpty(),
            isLocked = isLocked,
            properties = properties,
        )
    }

    private fun labelField(kind: Label.Kind, fields: MutableList<Field>) {
        val field = reader.field(if (kind == Label.Kind.GLOBAL) FieldOwner.GLOBAL_LABEL else FieldOwner.LABEL, fields)
        if (field.kind == FieldKind.INTERSHEET_REFERENCES) fields[0] = field else fields += field
    }

    /** The field of a global label that lists the sheets it is on, before a file says anything of it. */
    private fun references() = Field(
        FieldKind.INTERSHEET_REFERENCES,
        checkNotNull(FieldKind.INTERSHEET_REFERENCES.fixedName),
        StyledText("\${INTERSHEET_REFS}", PLAIN_TEXT.copy(vertical = VerticalAlign.CENTER)),
        isVisible = false,
    )

    private fun textBox(): TextBox {
        val box = TextBoxReader(reader, reader.text(), isUpsideDown = false)
        var isExcluded = false
        parts {
            if (it == Word.EXCLUDE_FROM_SIM) {
                isExcluded = reader.onlyFlag()
            } else if (!box.part(it)) {
                reader.unexpected()
            }
        }
        return TextBox(itemId, box.box(), isExcluded, isLocked, properties)
    }

    private fun cell(): TableCell {
        val box = TextBoxReader(reader, reader.text(), isUpsideDown = false)
        var isExcluded = false
        var columns = 1
        var rows = 1
        parts {
            when (it) {
                Word.EXCLUDE_FROM_SIM -> isExcluded = reader.onlyFlag()
                Word.SPAN -> {
                    columns = reader.int()
                    rows = reader.int()
                    reader.close()
                }
                else -> if (!box.part(it)) reader.unexpected()
            }
        }
        return TableCell(itemId, box.box(), columns, rows, isExcluded, isLocked, properties)
    }

    private fun table(): TextTable {
        var columnCount = 0
        var widths = emptyList<Int>()
        var heights = emptyList<Int>()
        val cells = mutableListOf<TableCell>()
        var table = TextTable(Uuid.NIL, widths, heights, cells, border = PLAIN_STROKE, separators = PLAIN_STROKE)
        parts { part ->
            when (part) {
                Word.COLUMN_COUNT -> columnCount = reader.int().also { reader.close() }
                Word.COLUMN_WIDTHS -> widths = lengths()
                Word.ROW_HEIGHTS -> heights = lengths()
                Word.CELLS -> reader.lists { if (it == Word.TABLE_CELL) cells += ItemReader(reader).cell() else reader.unexpected() }
                Word.BORDER -> reader.lists {
                    table = when (it) {
                        Word.EXTERNAL -> table.copy(hasBorder = reader.onlyFlag())
                        Word.HEADER -> table.copy(hasHeaderLine = reader.onlyFlag())
                        Word.STROKE -> table.copy(border = reader.stroke(PLAIN_STROKE))
                        else -> reader.unexpected()
                    }
                }
                Word.SEPARATORS -> reader.lists {
                    table = when (it) {
                        Word.ROWS -> table.copy(hasRowLines = reader.onlyFlag())
                        Word.COLS -> table.copy(hasColumnLines = reader.onlyFlag())
                        Word.STROKE -> table.copy(separators = reader.stroke(PLAIN_STROKE))
                        else -> reader.unexpected()
                    }
                }
                else -> reader.unexpected()
            }
        }
        if (cells.isEmpty()) reader.fail("a table has cells")
        if (columnCount <= 0) reader.fail("a table has columns")
        if (cells.size % columnCount != 0) reader.fail("the last row of a table is not whole")
        return table.copy(
            id = itemId,
            columnWidths = List(columnCount) { widths.getOrElse(it) { 0 } },
            rowHeights = List(cells.size / columnCount) { heights.getOrElse(it) { 0 } },
            isLocked = isLocked,
            properties = properties,
        )
    }

    private fun lengths(): List<Int> = buildList { while (reader.next() != Token.CLOSE) add(reader.currentLength()) }

    /** Reads a group. Its members need not be read yet, nor be on the sheet at all. */
    fun group(): Group {
        var name = ""
        var source: LibraryId? = null
        val members = linkedSetOf<Uuid>()
        reader.next()
        if (reader.token != Token.OPEN && reader.token != Token.CLOSE) {
            name = reader.currentName()
            reader.next()
        }
        reader.restOfLists { word ->
            part(word) {
                when (it) {
                    Word.LIB_ID -> source = libraryId()
                    Word.MEMBERS -> while (reader.next() != Token.CLOSE) Uuid.parse(reader.currentText())?.let(members::add)
                    else -> reader.unexpected()
                }
            }
        }
        return Group(itemId, name, members, source, isLocked, properties)
    }

    private fun libraryId(): LibraryId {
        val text = reader.anyText().replace("{slash}", "/")
        reader.close()
        return LibraryId.parse(text) ?: reader.fail("$text has a character a library may not have in a name")
    }

    private fun sheetPin(): SheetPin {
        val name = reader.text()
        val shape = reader.oneOf(PIN_SHAPES)
        var pin = SheetPin(Uuid.NIL, StyledText(name, PLAIN_TEXT), Point.ZERO, SheetSide.LEFT, shape)
        parts {
            pin = when (it) {
                Word.AT -> {
                    val at = reader.point()
                    val side = SIDES[reader.double()] ?: reader.fail("a pin is on one of four sides")
                    reader.close()
                    pin.copy(at = at, side = side, content = pin.content.copy(format = side.spin.applyTo(pin.content.format)))
                }
                Word.EFFECTS -> pin.copy(content = reader.schematicEffects(pin.content, areOverbarsOld = true).first)
                else -> reader.unexpected()
            }
        }
        return pin.copy(id = itemId, properties = properties)
    }

    private fun sheet(): Sheet {
        var sheet = Sheet(Uuid.NIL, Point.ZERO, Point.ZERO, emptyList())
        val fields = mutableListOf<Field>()
        val pins = mutableListOf<SheetPin>()
        val instances = mutableListOf<SheetInstance>()
        parts { word ->
            sheet = when (word) {
                Word.AT -> sheet.copy(at = reader.onlyPoint())
                Word.SIZE -> sheet.copy(size = reader.onlyPoint())
                Word.FIELDS_AUTOPLACED -> sheet.copy(areFieldsAutoplaced = reader.flagOrBare())
                Word.STROKE -> reader.stroke(PLAIN_STROKE).let { sheet.copy(borderWidth = it.width, borderColor = it.color) }
                Word.FILL -> sheet.copy(background = sheetFill())
                Word.PROPERTY -> sheet.also { fields += sheetField(fields) }
                Word.PIN -> sheet.also { pins += ItemReader(reader).sheetPin() }
                Word.INSTANCES -> sheet.also {
                    instances.clear()
                    reader.instances { project, path -> instances += sheetInstance(project, path, sheet.attributes) }
                }
                else -> sheet.copy(attributes = reader.attribute(word, sheet.attributes) ?: reader.unexpected())
            }
        }
        if (fields.find(FieldKind.SHEET_NAME) == null) reader.fail("a sheet has a name")
        if (fields.find(FieldKind.SHEET_FILE) == null) reader.fail("a sheet has a file")
        val read = sheet.copy(id = itemId, fields = fields, instances = instances, isLocked = isLocked, properties = properties)
        return read.copy(pins = pins.map { it.copy(at = read.onEdge(it.at, it.side)) })
    }

    private fun sheetFill(): Color {
        var color = Color.UNSPECIFIED
        reader.lists {
            when (it) {
                Word.COLOR -> color = reader.onlyColor()
                Word.TYPE -> reader.skip()
                else -> reader.unexpected()
            }
        }
        return color
    }

    /** Older files gave the fields of a sheet by their order, the name before the file. */
    private fun sheetField(fields: List<Field>): Field {
        val field = reader.field(FieldOwner.SHEET, fields)
        if (reader.version >= Versions.SHEET_FIELDS_BY_NAME) return field
        val kind = if (fields.isEmpty()) FieldKind.SHEET_NAME else FieldKind.SHEET_FILE
        return field.copy(kind = kind, name = checkNotNull(kind.fixedName))
    }

    private fun sheetInstance(project: String, path: UuidPath, own: Attributes): SheetInstance {
        var page = ""
        val variants = linkedMapOf<String, Variant>()
        reader.lists {
            when (it) {
                Word.PAGE -> page = reader.onlyPage()
                Word.VARIANT -> reader.variant(own, variants, reader.version < Versions.VARIANT_PARTS_AS_NAMED)
                else -> reader.unexpected()
            }
        }
        return SheetInstance(path, page, project, variants)
    }

    private fun emptyField(kind: FieldKind, at: Point) = Field(kind, checkNotNull(kind.fixedName), StyledText("", PLAIN_TEXT), at)

    private fun List<Field>.withTexts(texts: Map<FieldKind, String>) = map { field ->
        texts[field.kind]?.let { field.withText(it) } ?: field
    }

    private fun symbolInstances(symbol: Symbol, instances: MutableList<SymbolInstance>, given: MutableMap<FieldKind, String>) {
        reader.instances { project, path ->
            val instance = symbolInstance(project, path, symbol.attributes, given)
            instances.removeAll { it.path == path }
            instances += instance
            if (instances.size == 1) given[FieldKind.REFERENCE] = instance.reference
        }
    }

    private fun symbol(): Symbol {
        var symbol = Symbol(Uuid.NIL, LibraryId.NONE, at = Point.ZERO)
        val fields = mutableListOf<Field>()
        val pins = mutableListOf<PlacedPin>()
        val instances = mutableListOf<SymbolInstance>()
        val given = mutableMapOf<FieldKind, String>()
        parts { word ->
            symbol = when (word) {
                Word.LIB_NAME -> symbol.copy(localName = reader.onlyText().replace("{slash}", "/"))
                Word.LIB_ID -> symbol.copy(source = libraryId())
                Word.AT -> symbol.copy(at = reader.point(), orientation = turn())
                Word.MIRROR -> symbol.copy(orientation = symbol.orientation + mirroring())
                Word.UNIT -> symbol.copy(unit = reader.int().also { reader.close() })
                Word.CONVERT, Word.BODY_STYLE -> symbol.copy(bodyStyle = reader.int().also { reader.close() })
                Word.PIN_MAP_OVERRIDE -> symbol.copy(pinMap = reader.pinMapChoice())
                Word.PASSTHROUGH -> symbol.copy(
                    passthrough =
                    PASSTHROUGHS[reader.onlyText().uppercase()]
                        ?: reader.fail("a symbol passes nets through by default, or not, or always"),
                )
                Word.FIELDS_AUTOPLACED -> symbol.copy(areFieldsAutoplaced = reader.flagOrBare())
                Word.DEFAULT_INSTANCE -> symbol.also { symbolInstance("", UuidPath(), symbol.attributes, given) }
                Word.INSTANCES -> symbol.also { symbolInstances(symbol, instances, given) }
                Word.PROPERTY -> symbolField(symbol, fields).also { given -= fields.lastOrNull()?.kind ?: FieldKind.USER }
                Word.PIN -> symbol.also { pins += placedPin() }
                else -> symbol.copy(attributes = reader.attribute(word, symbol.attributes) ?: reader.unexpected())
            }
        }
        fields += FieldKind.OF_SYMBOLS.filter { fields.find(it) == null }.map { emptyField(it, symbol.at) }
        return symbol.copy(
            id = itemId,
            localName = symbol.localName.takeIf { !it.isNullOrEmpty() && it != symbol.source.toString() },
            unit = instances.firstOrNull()?.unit ?: symbol.unit,
            fields = fields.withTexts(given).fixedFirst(),
            pins = pins,
            instances = instances,
            isLocked = isLocked,
            properties = properties,
        )
    }

    private fun turn(): SymbolOrientation {
        val angle = reader.double().toInt()
        if (angle !in 0..THREE_QUARTERS || angle % QUARTER != 0) reader.fail("a symbol is turned by quarters")
        reader.close()
        return SymbolOrientation.ofQuarters(angle / QUARTER)
    }

    private fun mirroring(): SymbolOrientation {
        reader.next()
        val mirroring = when (reader.word) {
            Word.X -> SymbolOrientation.MIRROR_X
            Word.Y -> SymbolOrientation.MIRROR_Y
            else -> reader.unexpected()
        }
        reader.close()
        return mirroring
    }

    /** Keeps a field, but for two that once said a symbol takes no part in simulations. */
    private fun symbolField(symbol: Symbol, fields: MutableList<Field>): Symbol {
        val field = reader.field(FieldOwner.SYMBOL, fields)
        val off = when (field.name) {
            "Sim.Enable" -> "0"
            "Spice_Netlist_Enabled" -> "N"
            else -> null
        }
        if (off == null) {
            fields += field
            return symbol
        }
        return symbol.copy(attributes = symbol.attributes.copy(isExcludedFromSimulation = field.text == off))
    }

    /** Reads an instance. Older ones [give] texts of the symbol's fields as well. */
    private fun symbolInstance(project: String, path: UuidPath, own: Attributes, give: MutableMap<FieldKind, String>): SymbolInstance {
        var instance = SymbolInstance(path, "", project = project)
        val variants = linkedMapOf<String, Variant>()
        reader.lists {
            when (it) {
                Word.REFERENCE -> instance = instance.copy(reference = reader.onlyText())
                Word.UNIT -> instance = instance.copy(unit = reader.int().also { reader.close() })
                Word.VALUE -> give[FieldKind.VALUE] = reader.tildeText().also { reader.close() }
                Word.FOOTPRINT -> give[FieldKind.FOOTPRINT] = reader.tildeText().also { reader.close() }
                Word.VARIANT -> reader.variant(own, variants, reader.version < Versions.VARIANT_PARTS_AS_NAMED)
                else -> reader.unexpected()
            }
        }
        return if (variants.isEmpty()) instance else instance.copy(variants = variants)
    }

    private fun placedPin(): PlacedPin {
        val number = reader.text()
        var id: Uuid? = null
        var alternate = ""
        val pinProperties = mutableMapOf<String, String>()
        reader.lists {
            when (it) {
                Word.ALTERNATE -> alternate = reader.onlyText()
                Word.UUID -> if (reader.version >= Versions.PIN_IDS) id = reader.onlyId() else reader.onlyText()
                Word.CUSTOM_PROPERTY -> reader.property(pinProperties)
                else -> reader.unexpected()
            }
        }
        return PlacedPin(number, id ?: Uuid.random(), alternate, pinProperties)
    }

    private companion object {
        const val ENTRY_SIZE = 100 * MIL
        const val QUARTER = 90
        const val THREE_QUARTERS = 270
    }
}

/** Reads the number of a page: it has no blanks, and is `#` where there is none. */
internal fun KicadReader.onlyPage(): String {
    val page = onlyText()
    return if (page.isEmpty()) "#" else page.filterNot { it == ' ' || it == '\t' || it == '\n' || it == '\r' }
}
