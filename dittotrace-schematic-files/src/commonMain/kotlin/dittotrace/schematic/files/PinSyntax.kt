package dittotrace.schematic.files

import dittotrace.drawing.StyledText
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.effects
import dittotrace.files.flag
import dittotrace.files.int
import dittotrace.files.lists
import dittotrace.files.oneOf
import dittotrace.files.onlyFlag
import dittotrace.files.onlyLength
import dittotrace.files.point
import dittotrace.files.properties
import dittotrace.files.property
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.geometry.Point
import dittotrace.model.withBracedOverbars
import dittotrace.netlist.text
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinAlternate
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PinNumberDisplay
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.int
import dittotrace.syntax.list

private val TYPES = mapOf(
    Word.INPUT to PinType.INPUT,
    Word.OUTPUT to PinType.OUTPUT,
    Word.BIDIRECTIONAL to PinType.BIDIRECTIONAL,
    Word.TRI_STATE to PinType.TRI_STATE,
    Word.PASSIVE to PinType.PASSIVE,
    Word.FREE to PinType.FREE,
    Word.UNSPECIFIED to PinType.UNSPECIFIED,
    Word.POWER_IN to PinType.POWER_INPUT,
    Word.POWER_OUT to PinType.POWER_OUTPUT,
    Word.OPEN_COLLECTOR to PinType.OPEN_COLLECTOR,
    Word.OPEN_EMITTER to PinType.OPEN_EMITTER,
    Word.NO_CONNECT to PinType.NO_CONNECT,
    Word.UNCONNECTED to PinType.NO_CONNECT,
)

private val SHAPES = mapOf(
    Word.LINE to PinShape.LINE,
    Word.INVERTED to PinShape.INVERTED,
    Word.CLOCK to PinShape.CLOCK,
    Word.INVERTED_CLOCK to PinShape.INVERTED_CLOCK,
    Word.INPUT_LOW to PinShape.INPUT_LOW,
    Word.CLOCK_LOW to PinShape.CLOCK_LOW,
    Word.OUTPUT_LOW to PinShape.OUTPUT_LOW,
    Word.EDGE_CLOCK_HIGH to PinShape.FALLING_EDGE_CLOCK,
    Word.NON_LOGIC to PinShape.NON_LOGIC,
)

private val DISPLAYS = PinNumberDisplay.entries.associateBy { Word.valueOf(it.name) }

private val DIRECTIONS = mapOf(0 to PinDirection.RIGHT, 90 to PinDirection.UP, 180 to PinDirection.LEFT, 270 to PinDirection.DOWN)

/** The first word for each value: the one it is written with. */
private fun <T> namesOf(words: Map<Word, T>): Map<T, String> =
    words.entries.reversed().associate { (word, value) -> value to word.spelling }

private val TYPE_NAMES = namesOf(TYPES)
private val SHAPE_NAMES = namesOf(SHAPES)
private val ANGLES = DIRECTIONS.entries.associate { (angle, direction) -> direction to angle }

internal fun KicadReader.pin(unit: Int, bodyStyle: Int): LibraryPin {
    val type = oneOf(TYPES)
    var pin = LibraryPin("", "", type, oneOf(SHAPES), unit = unit, bodyStyle = bodyStyle)
    val alternates = linkedMapOf<String, PinAlternate>()
    val properties = mutableMapOf<String, String>()
    while (next() != Token.CLOSE) {
        if (word == Word.HIDE) {
            pin = pin.copy(isVisible = false)
            continue
        }
        if (token != Token.OPEN) unexpected()
        next()
        pin = when (word) {
            Word.AT -> {
                val at = point()
                val direction = DIRECTIONS[int()] ?: fail("a pin lies along an axis")
                close()
                pin.copy(at = Point(at.x, -at.y), direction = direction)
            }
            Word.LENGTH -> pin.copy(length = onlyLength())
            Word.NUMBER_DISPLAY -> pin.copy(numberDisplay = oneOf(DISPLAYS).also { close() })
            Word.STACK_ICON_ON_NAME -> pin.copy(showsStackAtName = onlyFlag())
            Word.HIDE -> pin.copy(isVisible = !onlyFlag())
            Word.NAME -> pinText().let { pin.copy(name = it.text, nameSize = it.format.size.y) }
            Word.NUMBER -> pinText().let { pin.copy(number = it.text, numberSize = it.format.size.y) }
            Word.ALTERNATE -> pin.also {
                val name = text()
                alternates[name] = PinAlternate(name, oneOf(TYPES), oneOf(SHAPES))
                close()
            }
            Word.CUSTOM_PROPERTY -> pin.also { property(properties) }
            else -> unexpected()
        }
    }
    return if (alternates.isEmpty() && properties.isEmpty()) pin else pin.copy(alternates = alternates, properties = properties)
}

private fun KicadReader.pinText(): StyledText {
    val text = tildeText().let { if (version < Versions.BRACED_OVERBARS) withBracedOverbars(it) else it }
    var content = StyledText(text, PLAIN_TEXT)
    lists { if (it == Word.EFFECTS) content = effects(content, boldIsWider = false).first else unexpected() }
    return content
}

internal fun SyntaxWriter.pin(pin: LibraryPin): Unit = list("pin") {
    word(TYPE_NAMES.getValue(pin.type))
    word(SHAPE_NAMES.getValue(pin.shape))
    list("at") {
        units(pin.at.x, PLACES)
        units(-pin.at.y, PLACES)
        int(ANGLES.getValue(pin.direction))
    }
    list("length") { units(pin.length, PLACES) }
    if (!pin.isVisible) flag("hide", true)
    pinText("name", pin.name, pin.nameSize)
    pinText("number", pin.number, pin.numberSize)
    if (pin.numberDisplay != PinNumberDisplay.ALL) list("number_display") { word(pin.numberDisplay.name.lowercase()) }
    if (pin.showsStackAtName) flag("stack_icon_on_name", true)
    for (alternate in pin.alternates.values.sortedBy { it.name }) {
        if (alternate.name.isEmpty()) continue
        list("alternate") {
            string(alternate.name)
            word(TYPE_NAMES.getValue(alternate.type))
            word(SHAPE_NAMES.getValue(alternate.shape))
        }
    }
    properties(pin.properties)
}

private fun SyntaxWriter.pinText(name: String, text: String, size: Int) = list(name) {
    string(text)
    list("effects") {
        list("font") {
            list("size") {
                units(size, PLACES)
                units(size, PLACES)
            }
        }
    }
}
