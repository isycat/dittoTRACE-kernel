package dittotrace.schematic.simulation

import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.textBox
import dittotrace.geometry.Point
import dittotrace.model.compareNatural
import dittotrace.model.referencePrefix
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.named
import dittotrace.simulation.LibraryFiles
import dittotrace.simulation.ModelField
import dittotrace.simulation.ModelLibraries
import dittotrace.simulation.PlainSource
import dittotrace.simulation.modelFrom
import dittotrace.simulation.pinText

/**
 * The schematic with the fields for simulation as they are named now, where an older version of KiCad wrote them. Libraries
 * of models come from [files]. What is up to date stays the same object.
 */
fun Schematic.withCurrentModelFields(files: LibraryFiles): Schematic {
    val updater = ModelFieldUpdater(ModelLibraries(EmbeddedLibraries(embedded, files)))
    val changed = this.files.mapNotNull { (path, file) ->
        val symbols = HashMap<Int, Symbol>()
        file.items.forEach { handle, item ->
            if (item !is Symbol) return@forEach
            val fields = updater.updated(item, file.librarySymbol(item))
            if (fields != item.fields) symbols[handle] = item.copy(fields = fields)
        }
        if (symbols.isEmpty()) {
            null
        } else {
            path to
                file.copy(items = file.items.edited { symbols.forEach { (handle, it) -> set(handle, it) } })
        }
    }
    return if (changed.isEmpty()) this else withFiles(this.files + changed)
}

/** A [text] with the looks and the place of the [field] it came from; without one it is hidden. */
private class OldText(val text: String, private val field: Field?) {
    fun with(text: String) = OldText(text, field)

    fun named(name: String): Field {
        if (field == null) return Field(FieldKind.USER, name, StyledText(text, HIDDEN), isVisible = false)
        return Field(FieldKind.USER, name, StyledText(text, field.content.format), field.at, isVisible = field.isVisible)
    }

    companion object {
        val NONE = OldText("", null)
        private val HIDDEN = TextFormat(Point(LibraryPin.DEFAULT_TEXT_SIZE, LibraryPin.DEFAULT_TEXT_SIZE))
    }
}

private class ModelFieldUpdater(private val libraries: ModelLibraries) {
    fun updated(symbol: Symbol, library: LibrarySymbol?): List<Field> {
        val fields = symbol.fields
        return when {
            CURRENT.any { fields.named(it) != null } -> withCurrentNames(fields)
            OF_VERSION_6.any { fields.named(it) != null } -> fromVersion6(symbol, numbers(library))
            RENAMED.any { (old, _) -> fields.named(old) != null } -> renamed(symbol, numbers(library))
            else -> fields
        }
    }

    private fun numbers(library: LibrarySymbol?) =
        library?.pins.orEmpty().map { it.number }.sortedWith { a, b -> compareNatural(a, b, ignoreCase = true) }

    /** Mends what the first versions with today's fields wrote into them. */
    private fun withCurrentNames(fields: List<Field>): List<Field> {
        val type = fields.named(ModelField.TYPE)?.text.orEmpty().uppercase()
        return when {
            type == "POT" -> fields.with(ModelField.PINS) { it.replace("=+", "=r1").replace("=-", "=r0") }
            type.startsWith("RAND") -> fields.with(ModelField.TYPE) { if ("NORMAL" in type) type.replace("NORMAL", "GAUSSIAN") else it }
                .with(ModelField.PARAMETERS) {
                    val old = it.lowercase()
                    val new = old.replace("min=0 ", "").replace("max=0 ", "").replace("dt=", "ts=")
                    if (new == old) it else new
                }
            type == "MUTUAL" -> {
                val others = fields.filter { it.name != ModelField.TYPE }
                if (others.named(ModelField.DEVICE) != null) {
                    others.with(ModelField.DEVICE) { "K" }
                } else {
                    others + OldText.NONE.with("K").named(ModelField.DEVICE)
                }
            }
            else -> fields
        }
    }

    private fun List<Field>.with(name: String, change: (String) -> String) = map {
        if (it.name ==
            name
        ) {
            it.withText(change(it.text))
        } else {
            it
        }
    }

    private fun List<Field>.withValue(text: String) = map { if (it.kind == FieldKind.VALUE) it.withText(text) else it }

    /** Gives today's names to fields that some versions before 7 wrote with an underscore, and names the pins they counted. */
    private fun renamed(symbol: Symbol, numbers: List<String>): List<Field> = symbol.fields.map { field ->
        val name = RENAMED[field.name] ?: return@map field
        if (name != ModelField.PINS) return@map field.copy(name = name)
        val order = field.text.trimEnd(' ').split(' ')
        val isPassive = prefix(symbol).take(1) in listOf("R", "L", "C")
        val pins = if (isPassive && order.size == 2 && numbers.size == 2) {
            if (order[0] == "2") listOf("-", "+") else listOf("+", "-")
        } else {
            order
        }
        field.copy(name = name).withText(numbers.zip(pins) { number, pin -> "$number=$pin" }.joinToString(" "))
    }

    private fun prefix(symbol: Symbol) = referencePrefix(
        symbol.instances.firstOrNull()?.reference ?: symbol.field(FieldKind.REFERENCE)?.text.orEmpty(),
    )

    /** Version 6 had fields for the letter of the device, its model or the value, the library and the order of the pins. */
    private fun fromVersion6(symbol: Symbol, numbers: List<String>): List<Field> {
        val old = symbol.fields
        fun text(name: String) = old.named(name)?.let { OldText(it.text.trim(), it) } ?: OldText.NONE
        val kept = old.filter { it.name !in OF_VERSION_6 }
        val isFromValue = old.named(MODEL) == null
        val named = if (isFromValue) symbol.field(FieldKind.VALUE) else old.named(MODEL)
        val library = text(LIBRARY)
        val device = text(DEVICE)
        val model = OldText(named?.text.orEmpty().trim(), named)
        val pins = text(PINS).let { it.with(pinsInOrder(it.text)) }
        val updated = when {
            library.text.isNotEmpty() -> ofLibrary(library, model, pins, numbers)
            isFromValue && device.text in PLAIN && prefix(symbol).startsWith(device.text) -> Updated(emptyList(), pins, null)
            device.text == "V" || device.text == "I" -> ofSource(device, model, pins, numbers)
            else -> null
        } ?: asCode(device, model, library, pins, numbers)
        val pinField = if (updated.pins.text.isEmpty()) emptyList() else listOf(updated.pins.named(ModelField.PINS))
        val value = updated.constant ?: updated.pointer.takeIf { isFromValue }
        return (if (value != null) kept.withValue(value) else kept) + updated.fields + pinField
    }

    /**
     * What becomes of a symbol: new [fields] and its [pins]. A value that the fields were made from gets the [pointer] to them,
     * and a source of one voltage or current has that [constant] as its value.
     */
    private class Updated(val fields: List<Field>, val pins: OldText, val pointer: String?, val constant: String? = null)

    /** `{1 3 2}` as `1=1 3=2 2=3`: the symbol's pins in the order that the model has them. */
    private fun pinsInOrder(text: String) = text.split('{', ':', ',', ';', ' ', '}').filter { it.isNotEmpty() }
        .withIndex().joinToString(" ") { (i, number) -> "$number=${i + 1}" }

    private fun countedPins(numbers: List<String>) = numbers.withIndex().joinToString(" ") { (i, number) -> "$number=${i + 1}" }

    private fun ofLibrary(library: OldText, model: OldText, pins: OldText, numbers: List<String>): Updated? {
        val problems = mutableListOf<String>()
        val name = model.with(model.text.substringBefore(' '))
        val base = libraries.library(library.text, problems)?.takeIf { it.problems.isEmpty() }?.find(name.text) ?: return null
        val known = modelFrom(base, emptyMap(), numbers, problems)
        if (problems.isNotEmpty()) return null
        val nameField = name.named(ModelField.NAME)
        val fields = mutableListOf(library.named(ModelField.LIBRARY), nameField)
        val parameters = model.text.substringAfter(' ', "")
        if (parameters.isNotEmpty()) {
            fields +=
                model.with(parameters.replace(MEGA, "$1M$2")).named(ModelField.PARAMETERS).let { it.copy(at = beside(nameField)) }
        }
        val joined = if (pins.text.isEmpty()) pins.with(known.pinText().ifEmpty { countedPins(numbers) }) else pins
        return Updated(fields, joined, "\${SIM.NAME}")
    }

    /** Where a text goes that is read after the [field]. */
    private fun beside(field: Field): Point {
        val box = textBox(field.text, Point.ZERO, field.content.format)
        val step = (box.width + box.height * SPACE).toInt()
        return field.at + Point(if (field.content.format.horizontal == HorizontalAlign.RIGHT) -step else step, 0)
    }

    private fun ofSource(device: OldText, model: OldText, pins: OldText, numbers: List<String>): Updated? {
        val source = PlainSource.parse(device.text, model.text) ?: return null
        val fields = mutableListOf(device.named(ModelField.DEVICE), OldText.NONE.with(source.type.word).named(ModelField.TYPE))
        if (source.parameters.isNotEmpty()) fields += model.with(source.parameters).named(ModelField.PARAMETERS)
        val joined = if (pins.text.isEmpty()) pins.with(source.pinText(numbers)) else pins
        return Updated(fields, joined, "\${SIM.PARAMS}", source.value.ifEmpty { null })
    }

    /** What cannot be understood stays the code it was. */
    private fun asCode(device: OldText, model: OldText, library: OldText, pins: OldText, numbers: List<String>): Updated {
        val isPlain = device.text.isEmpty() && library.text.isEmpty()
        val code = "type=\"${device.text}\" model=\"${model.text}\" lib=\"${library.text}\""
        return Updated(
            listOf(
                device.with("SPICE").named(ModelField.DEVICE),
                (if (isPlain) model else OldText.NONE.with(code)).named(ModelField.PARAMETERS),
            ),
            if (pins.text.isEmpty()) pins.with(countedPins(numbers)) else pins,
            "\${SIM.PARAMS}",
        )
    }

    private companion object {
        const val DEVICE = "Spice_Primitive"
        const val PINS = "Spice_Node_Sequence"
        const val MODEL = "Spice_Model"
        const val LIBRARY = "Spice_Lib_File"
        val OF_VERSION_6 = setOf(DEVICE, PINS, MODEL, LIBRARY)
        val CURRENT = listOf(ModelField.DEVICE, ModelField.TYPE, ModelField.PINS, ModelField.PARAMETERS)
        val RENAMED = mapOf(
            "Sim_Type" to ModelField.TYPE,
            "Sim_Device" to ModelField.DEVICE,
            "Sim_Pins" to ModelField.PINS,
            "Sim_Params" to ModelField.PARAMETERS,
        )
        val PLAIN = setOf("R", "L", "C", "V", "I")

        /** SPICE writes `Meg` for what our parameters write `M` for. */
        val MEGA = Regex("([^a-z])M[eE][gG]($|[^a-z])")

        /** The gap between two texts, for each unit of their height. */
        const val SPACE = 1.25
    }
}
