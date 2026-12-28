package dittotrace.schematic.format

import dittotrace.drawing.StyledText
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.NOTES
import dittotrace.drawing.format.notes
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.compareNatural
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Passthrough
import dittotrace.schematic.PlacedPin
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.pinsOf
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.id
import dittotrace.yaml.read
import dittotrace.yaml.write

private const val SYMBOL = "symbol"
private const val SOURCE = "from"
private const val FILE = "symbol file"
private const val UNIT = "unit"
private const val BODY = "body"
private const val PASSTHROUGH = "passes nets on"
private const val USES = "uses"
private const val OTHER_PINS = "other pins"
private const val PINS = "pins"
private const val REFERENCE = "reference"
internal const val AUTO_TEXTS = "auto texts"

/** The way the field called [name] of a symbol at the middle of the sheet stands where nobody moved it: as the [library] has it. */
private fun Symbol.usualField(library: LibrarySymbol?, name: String, kind: FieldKind): Field {
    val inLibrary = library?.fields?.find { it.name == name } ?: return unsaidField(name, kind)
    return Field(
        kind,
        name,
        StyledText("", inLibrary.content.format),
        orientation.apply(inLibrary.at),
        inLibrary.isPrivate,
        inLibrary.isVisible,
        inLibrary.isNameShown,
        inLibrary.canAutoplace,
    )
}

/** The pins of a symbol in the order that their ids are counted in, each with its place among those of its number. */
internal fun Symbol.countedPins(library: LibrarySymbol?): List<Pair<PlacedPin, Int>> {
    val placed = library?.let { pinsOf(it) { Uuid.NIL }.map { (_, pin) -> pin } } ?: pins
    val counts = HashMap<String, Int>()
    return placed.map { pin -> pin to (counts[pin.number] ?: 0).also { counts[pin.number] = it + 1 } }
}

/** The id of the pin of a [symbol] that is the one after [count] others of its [number]. */
internal fun pinId(symbol: Uuid, number: String, count: Int): Uuid =
    IdMixer(IdMixer.Kind.SYMBOL_PIN).add(symbol).add(number).add(count).id()

/** Writes a [symbol] that is drawn from the [library] symbol in [file], and that is at several places what [showings] say. */
internal fun YamlWriter.symbol(symbol: Symbol, library: LibrarySymbol?, file: String?, showings: List<Showing>) {
    val first = showings.firstOrNull()
    text(SYMBOL, first?.name ?: symbol.field(FieldKind.REFERENCE)?.text.orEmpty())
    line("id") { id(symbol.id) }
    text(SOURCE, symbol.source.toString())
    file?.let { text(FILE, it) }
    val unit = first?.unit ?: symbol.unit
    if (unit != 1) line(UNIT) { whole(unit.toLong()) }
    if (symbol.bodyStyle != 1) line(BODY) { whole(symbol.bodyStyle.toLong()) }
    val values = LineValues(SymbolForm)
    values[SymbolForm.at] = symbol.at
    SymbolForm.set(values, symbol.orientation)
    values.say(SymbolForm.isLocked, symbol.isLocked)
    line("at") { write(values) }
    attributes(symbol.attributes)
    pinMap(symbol.pinMap)
    if (symbol.passthrough != Passthrough.DEFAULT) flag(PASSTHROUGH, symbol.passthrough == Passthrough.FORCE)
    pins(symbol, library)
    fieldTexts(symbol.fields, FieldKind.OF_SYMBOLS) { it.kind == FieldKind.REFERENCE }
    if (symbol.areFieldsAutoplaced) flag(AUTO_TEXTS, true)
    fieldPlaces(symbol.fields, symbol.at) { symbol.usualField(library, it.name, it.kind) }
    showings(REFERENCE, showings, symbol.attributes)
    notes(symbol.properties)
}

private fun YamlWriter.pins(symbol: Symbol, library: LibrarySymbol?) {
    // Without a library symbol nothing else says which pins there are.
    if (library == null) texts(PINS, symbol.pins.map { it.number })
    val pins = symbol.countedPins(library).sortedWith { a, b ->
        compareNatural(a.first.number, b.first.number).let { if (it != 0) it else a.second.compareTo(b.second) }
    }
    fun isPlain(pin: PlacedPin, count: Int) = count == 0 && pin.properties.isEmpty()
    section(USES) {
        for ((pin, count) in pins) if (pin.alternate.isNotEmpty() && isPlain(pin, count)) text(pin.number, pin.alternate)
    }
    list(OTHER_PINS, pins.filter { (pin, count) -> (pin.alternate.isNotEmpty() || pin.properties.isNotEmpty()) && !isPlain(pin, count) }) {
        val (pin, count) = it
        item {
            text("pin", pin.number)
            if (count > 0) line("after others") { whole(count.toLong()) }
            if (pin.alternate.isNotEmpty()) text("use", pin.alternate)
            notes(pin.properties)
        }
    }
}

/** A symbol that was read, and the name of its symbol file. */
internal class ReadSymbol(val symbol: Symbol, val file: String?)

/** Reads a symbol, whose library symbol [find] finds by the name of its file. */
internal fun YamlNode.symbol(find: (String) -> LibrarySymbol?): ReadSymbol {
    val entries = Entries(this)
    val reference = entries.need(SYMBOL).text()
    val id = entries.need("id").line().id()
    val source = entries.need(SOURCE).let { node -> node.text().let { LibraryId.parse(it) ?: node.fail("'$it' is no name of a symbol") } }
    val file = entries.take(FILE)
    val library = file?.let { node -> find(node.text()) ?: node.fail("There is no symbol file '${node.text()}' in this project") }
    val unit = entries.take(UNIT)?.unit() ?: 1
    val body = entries.take(BODY)?.unit() ?: 1
    val place = entries.need("at")
    val values = LineValues(SymbolForm).also { values -> place.line().let { line -> line.read(values).also { line.finish() } } }
    val attributes = entries.attributes()
    val plain = Symbol(
        id,
        source,
        at = checkNotNull(values[SymbolForm.at]),
        orientation = SymbolForm.orientation(values) ?: place.fail("A symbol can't lie like this"),
        unit = unit,
        bodyStyle = body,
        attributes = attributes,
        pinMap = entries.pinMap(),
        passthrough = when (entries.take(PASSTHROUGH)?.flag()) {
            null -> Passthrough.DEFAULT
            true -> Passthrough.FORCE
            false -> Passthrough.BLOCK
        },
        areFieldsAutoplaced = entries.flag(AUTO_TEXTS),
        isLocked = SymbolForm.isLocked in values,
    )
    val symbol = plain.copy(
        pins = entries.pins(plain, library),
        fields = entries.symbolFields(plain, library, reference),
        instances = entries.showings(REFERENCE, reference, unit, attributes).map {
            SymbolInstance(it.path, it.name, it.unit, variants = it.variants, lacksSuffix = it.lacksSuffix)
        },
        properties = entries.notes(),
    )
    entries.finish()
    return ReadSymbol(symbol, file?.text())
}

private fun Entries.pins(symbol: Symbol, library: LibrarySymbol?): List<PlacedPin> {
    val numbers = take(PINS)?.texts() ?: library?.pins.orEmpty()
        .filter { it.bodyStyle == 0 || it.bodyStyle == symbol.bodyStyle }.map { it.number }
    val uses = take(USES)?.map { it.text() }.orEmpty()
    val others = HashMap<Pair<String, Int>, PlacedPin>()
    take(OTHER_PINS)?.items { node ->
        val pin = Entries(node)
        val number = pin.need("pin").text()
        val count = pin.take("after others")?.unit() ?: 0
        others[number to count] = PlacedPin(number, Uuid.NIL, pin.text("use"), pin.take(NOTES)?.notes().orEmpty())
        pin.finish()
    }
    val counts = HashMap<String, Int>()
    return numbers.map { number ->
        val count = counts[number] ?: 0
        counts[number] = count + 1
        val plain = others[number to count] ?: PlacedPin(number, Uuid.NIL, if (count == 0) uses[number].orEmpty() else "")
        plain.copy(id = pinId(symbol.id, number, count))
    }
}

private val SYMBOL_KINDS = FieldKind.OF_SYMBOLS.associateBy { it.fixedName }

private fun Entries.symbolFields(symbol: Symbol, library: LibrarySymbol?, reference: String): List<Field> {
    val texts = take(FIELDS)?.map { it.text() }.orEmpty()
    return readFields(
        LinkedHashSet(FieldKind.OF_SYMBOLS.mapNotNull { it.fixedName }) + texts.keys,
        texts + (checkNotNull(FieldKind.REFERENCE.fixedName) to reference),
        take(TEXTS),
        symbol.at,
    ) { name -> symbol.usualField(library, name, SYMBOL_KINDS[name] ?: FieldKind.USER) }
}

/** The ids that pins get when the [schematic] is saved and opened, by those that they have now. */
fun savedPinIds(schematic: Schematic): Map<Uuid, Uuid> {
    val ids = HashMap<Uuid, Uuid>()
    for (sheet in schematic.files.values) {
        sheet.items.forEach { _, item ->
            if (item is Symbol) {
                for ((pin, count) in item.countedPins(sheet.librarySymbol(item))) ids[pin.id] = pinId(item.id, pin.number, count)
            }
        }
    }
    return ids - Uuid.NIL
}
