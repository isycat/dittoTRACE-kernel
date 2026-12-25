package dittotrace.schematic.files

import dittotrace.drawing.StyledText
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.currentName
import dittotrace.files.embeddedFiles
import dittotrace.files.lists
import dittotrace.files.onlyFlag
import dittotrace.files.onlyLength
import dittotrace.files.property
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.EmbeddedFiles
import dittotrace.model.LibraryId
import dittotrace.model.unescaped
import dittotrace.netlist.text
import dittotrace.schematic.AssociatedFootprint
import dittotrace.schematic.Attributes
import dittotrace.schematic.BodyStyles
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryItem
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.LibraryTextBox
import dittotrace.schematic.PinMap
import dittotrace.schematic.PowerScope
import dittotrace.syntax.Token

/** Reads one symbol of a library, or one a schematic keeps a copy of. */
internal class SymbolReader(private val reader: KicadReader) {
    private val fields = mutableListOf<Field>()
    private val items = mutableListOf<LibraryItem>()
    private val unitNames = linkedMapOf<Int, String>()
    private var unitCount = 1
    private var parent: String? = null
    private var power: PowerScope? = null
    private var bodyStyles: BodyStyles = BodyStyles.One
    private var attributes = Attributes.NONE
    private var pinNameOffset = LibrarySymbol.DEFAULT_PIN_NAME_OFFSET
    private var showsPinNames = true
    private var showsPinNumbers = true
    private var hasLockedUnits = false
    private var joinsPins = false
    private var joinedPins = emptyList<Set<String>>()
    private var keywords = ""
    private var filters = emptyList<String>()
    private var footprints = emptyList<AssociatedFootprint>()
    private var pinMaps = emptyList<PinMap>()
    private var files = EmbeddedFiles.NONE

    /** Reads the rest of the list, whose first word was `symbol`. */
    fun read(): LibrarySymbol {
        val id = LibraryId.parse(name()) ?: reader.fail("the name of a symbol has a character it may not have")
        reader.lists { part(it, id.name) }
        if (reader.version < Versions.NAMED_BODY_STYLES && bodyStyles.count == 1 && items.any { it.bodyStyle > 1 }) {
            bodyStyles = BodyStyles.DeMorgan
        }
        for (kind in FieldKind.OF_SYMBOLS) if (fields.none { it.kind == kind }) fields += missing(kind)
        return LibrarySymbol(
            id, fields, items, parent, unitCount, unitNames, bodyStyles, power, attributes, pinNameOffset, showsPinNames, showsPinNumbers,
            hasLockedUnits, joinsPins, joinedPins, keywords, filters, footprints, pinMaps, files,
        ).ordered()
    }

    private fun missing(kind: FieldKind) = Field(
        kind,
        checkNotNull(kind.fixedName),
        StyledText("", PLAIN_TEXT),
        isVisible = kind == FieldKind.REFERENCE || kind == FieldKind.VALUE,
    )

    private fun name(): String = reader.text().replace("{slash}", "/")

    private fun part(word: Word, name: String) = with(reader) {
        when (word) {
            Word.POWER -> power()
            Word.BODY_STYLES -> bodyStyles()
            Word.PIN_NAMES -> pinNames()
            Word.PIN_NUMBERS -> pinNumbers()
            Word.ASSOCIATED_FOOTPRINTS -> footprints = associatedFootprints()
            Word.PIN_MAPS -> this@SymbolReader.pinMaps = pinMaps()
            Word.EXCLUDE_FROM_SIM -> attributes = attributes.copy(isExcludedFromSimulation = onlyFlag())
            Word.IN_BOM -> attributes = attributes.copy(isExcludedFromParts = !onlyFlag())
            Word.ON_BOARD -> attributes = attributes.copy(isExcludedFromBoard = !onlyFlag())
            Word.IN_POS_FILES -> attributes = attributes.copy(isExcludedFromPositions = !onlyFlag())
            Word.DUPLICATE_PIN_NUMBERS_ARE_JUMPERS -> joinsPins = onlyFlag()
            Word.JUMPER_PIN_GROUPS -> joinedPins()
            Word.PROPERTY -> takeField(field(FieldOwner.LIBRARY_SYMBOL, fields))
            Word.EXTENDS -> {
                parent = this@SymbolReader.name()
                close()
            }
            Word.SYMBOL -> unit(name)
            Word.EMBEDDED_FONTS -> files = files.copy(hasFonts = onlyFlag())
            Word.EMBEDDED_FILES -> files = files.copy(files = embeddedFiles())
            else -> if (!drawn(word, 1, 1)) unexpected()
        }
    }

    private fun power() {
        power = PowerScope.GLOBAL
        if (reader.next() == Token.CLOSE) return
        when (reader.word) {
            Word.LOCAL -> power = PowerScope.LOCAL
            Word.GLOBAL -> Unit
            else -> reader.unexpected()
        }
        reader.close()
    }

    private fun bodyStyles() {
        val names = mutableListOf<String>()
        while (reader.next() != Token.CLOSE) {
            if (reader.word == Word.DEMORGAN) bodyStyles = BodyStyles.DeMorgan else names += reader.currentName()
        }
        if (names.isNotEmpty() && bodyStyles != BodyStyles.DeMorgan) bodyStyles = BodyStyles.Named(names)
    }

    private fun pinNames() {
        while (reader.next() != Token.CLOSE) {
            if (reader.token == Token.WORD && reader.word == Word.HIDE) {
                showsPinNames = false
                continue
            }
            reader.next()
            when (reader.word) {
                Word.OFFSET -> pinNameOffset = reader.onlyLength()
                Word.HIDE -> showsPinNames = !reader.onlyFlag()
                else -> reader.unexpected()
            }
        }
    }

    private fun pinNumbers() {
        while (reader.next() != Token.CLOSE) {
            if (reader.token == Token.WORD && reader.word == Word.HIDE) {
                showsPinNumbers = false
                continue
            }
            reader.next()
            if (reader.word != Word.HIDE) reader.unexpected()
            showsPinNumbers = !reader.onlyFlag()
        }
    }

    private fun joinedPins() {
        val groups = mutableListOf<Set<String>>()
        while (reader.next() != Token.CLOSE) {
            if (reader.token != Token.OPEN) reader.unexpected()
            joinedGroup().ifEmpty { null }?.let(groups::add)
        }
        joinedPins = groups
    }

    private fun joinedGroup(): Set<String> {
        val pins = linkedSetOf<String>()
        while (reader.next() != Token.CLOSE) {
            if (reader.token != Token.STRING) reader.unexpected()
            pins += reader.currentText()
        }
        return pins - ""
    }

    /** Keeps [field], or what it says where it is one that KiCad hides other things in. */
    private fun takeField(field: Field) {
        when (field.name) {
            "ki_keywords" -> keywords = field.text
            "ki_description" -> {
                val old = fields.find { it.kind == FieldKind.DESCRIPTION } ?: missing(FieldKind.DESCRIPTION)
                fields -= old
                fields += old.withText(field.text)
            }
            "ki_fp_filters" -> filters = field.text.split(' ', '\t', '\r', '\n').filter { it.isNotEmpty() }.map { unescaped(it) }
            "ki_locked" -> hasLockedUnits = true
            else -> fields += field
        }
    }

    /** Reads what one unit is drawn from in one body style: both are numbers at the end of its name. */
    private fun unit(symbolName: String) {
        val name = name()
        if (!name.startsWith(symbolName)) reader.fail("a unit has the name of its symbol before its number")
        val numbers = name.drop(symbolName.length + 1).split('_').filter { it.isNotEmpty() }.map { it.toIntOrNull() }
        val unit = numbers.getOrNull(0)
        val bodyStyle = numbers.getOrNull(1)
        if (numbers.size != 2 || unit == null ||
            bodyStyle == null
        ) {
            reader.fail("a unit's name ends in its number and that of its body style")
        }
        unitCount = maxOf(unitCount, unit)
        reader.lists {
            if (it == Word.UNIT_NAME) {
                unitNames[unit] = reader.text()
                reader.close()
            } else if (!drawn(it, unit, bodyStyle)) {
                reader.unexpected()
            }
        }
    }

    /** Reads something drawn; false where [word] starts nothing of the kind. */
    private fun drawn(word: Word, unit: Int, bodyStyle: Int): Boolean {
        when (word) {
            Word.PIN -> items += reader.pin(unit, bodyStyle)
            Word.TEXT -> text(unit, bodyStyle)
            Word.TEXT_BOX -> items += textBox(unit, bodyStyle)
            in SHAPE_WORDS -> {
                val shape = ShapeReader(reader, word, isUpsideDown = true).read()
                items += LibraryGraphic(shape.graphic, unit, bodyStyle, shape.isPrivate, shape.properties)
            }
            else -> return false
        }
        return true
    }

    private fun privateMark(): Boolean {
        reader.next()
        val isPrivate = reader.word == Word.PRIVATE
        if (isPrivate) reader.next()
        return isPrivate
    }

    private fun text(unit: Int, bodyStyle: Int) {
        val isPrivate = privateMark()
        var content = StyledText(reader.currentName(), PLAIN_TEXT)
        var at = Point.ZERO
        var isVisible = true
        val properties = mutableMapOf<String, String>()
        reader.lists {
            when (it) {
                Word.AT -> reader.placeAndAngle { place, tenths ->
                    at = Point(place.x, -place.y)
                    content = content.copy(format = content.format.copy(angle = Angle.ofTenths(tenths.degrees)))
                }
                Word.EFFECTS -> {
                    val (read, shows) = reader.schematicEffects(content, areOverbarsOld = true)
                    content = read
                    isVisible = shows ?: isVisible
                }
                Word.CUSTOM_PROPERTY -> reader.property(properties)
                else -> reader.unexpected()
            }
        }
        if (isVisible) {
            items += LibraryText(content, at, unit, bodyStyle, isPrivate, properties)
        } else {
            // Texts are always seen, so a hidden one of an older file is kept as a field.
            fields += Field(FieldKind.USER, "Field${FIRST_FREE_FIELD + fields.size}", content, at, isPrivate, isVisible = false)
        }
    }

    private fun textBox(unit: Int, bodyStyle: Int): LibraryItem {
        val isPrivate = privateMark()
        val box = TextBoxReader(reader, reader.currentName(), isUpsideDown = true)
        val properties = mutableMapOf<String, String>()
        reader.lists {
            if (it == Word.CUSTOM_PROPERTY) {
                reader.property(properties)
            } else if (!box.part(it)) {
                reader.unexpected()
            }
        }
        return LibraryTextBox(box.box(), unit, bodyStyle, isPrivate, properties)
    }

    private companion object {
        const val FIRST_FREE_FIELD = 42
    }
}
