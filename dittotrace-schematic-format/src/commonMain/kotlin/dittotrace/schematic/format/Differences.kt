package dittotrace.schematic.format

import dittotrace.drawing.format.Entries
import dittotrace.model.LibraryId
import dittotrace.schematic.Attributes
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.Variant
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

internal const val VARIANTS = "variants"
private const val NOT_FITTED = "not fitted"
private const val LEAVES_OUT = "leaves out"
private const val PIN_MAP = "pin map"
private const val PIN_MAP_KIND = "pin map kind"
private const val PINS_TO_PADS = "pins to pads"
private const val OTHER_SYMBOL = "other symbol"

/** What something can be left out of: the word for it, how a variant says so, and where it is in [Attributes]. */
private class LeftOut(
    val word: String,
    val inVariant: String,
    val get: (Attributes) -> Boolean,
    val set: Attributes.(Boolean) -> Attributes,
)

private val LEFT_OUT = listOf(
    LeftOut("simulation", "not in simulation", { it.isExcludedFromSimulation }) { copy(isExcludedFromSimulation = it) },
    LeftOut("parts list", "not in parts list", { it.isExcludedFromParts }) { copy(isExcludedFromParts = it) },
    LeftOut("board", "not on board", { it.isExcludedFromBoard }) { copy(isExcludedFromBoard = it) },
    LeftOut("placement", "not in placement", { it.isExcludedFromPositions }) { copy(isExcludedFromPositions = it) },
)
private val FITTING = LeftOut("", NOT_FITTED, { it.isNotFitted }) { copy(isNotFitted = it) }

internal fun YamlWriter.attributes(attributes: Attributes) {
    if (attributes.isNotFitted) flag(NOT_FITTED, true)
    texts(LEAVES_OUT, LEFT_OUT.filter { it.get(attributes) }.map { it.word })
}

internal fun Entries.attributes(): Attributes {
    var attributes = Attributes(isNotFitted = flag(NOT_FITTED))
    val node = take(LEAVES_OUT) ?: return attributes
    for (word in node.texts()) {
        val kind = LEFT_OUT.find { it.word == word } ?: node.fail("Nothing can be left out of '$word'")
        attributes = kind.set(attributes, true)
    }
    return attributes
}

/** Writes which map of its pins a symbol uses. */
internal fun YamlWriter.pinMap(choice: PinMapChoice) {
    when (choice.mode) {
        PinMapChoice.Mode.LIBRARY_DEFAULT -> {}
        PinMapChoice.Mode.NAMED_MAP -> text(PIN_MAP, choice.map)
        else -> text(PIN_MAP_KIND, choice.mode.name.lowercase())
    }
    section(PINS_TO_PADS) { for ((pin, pad) in choice.edits) text(pin, pad) }
}

internal fun Entries.pinMap(): PinMapChoice {
    val map = take(PIN_MAP)?.text()
    val kind = take(PIN_MAP_KIND)?.let { node ->
        PinMapChoice.Mode.entries.find { it.name.lowercase() == node.text() } ?: node.fail("'${node.text()}' is no kind of pin map")
    }
    val edits = take(PINS_TO_PADS)?.map { it.text() }.orEmpty()
    return when {
        map != null -> PinMapChoice(PinMapChoice.Mode.NAMED_MAP, map, edits)
        kind == null && edits.isEmpty() -> PinMapChoice.DEFAULT
        else -> PinMapChoice(kind ?: PinMapChoice.Mode.LIBRARY_DEFAULT, "", edits)
    }
}

/** The variants that make a difference to an item with the attributes [own]. */
internal fun Map<String, Variant>.differing(own: Attributes): Map<String, Variant> = filterValues { it.differsFrom(own) }

/** Writes how an item that has the attributes [own] differs in each variant. */
internal fun YamlWriter.variants(variants: Map<String, Variant>, own: Attributes) = section(VARIANTS) {
    for (name in variants.keys.sorted()) {
        val variant = variants.getValue(name)
        section(name) {
            for (kind in LEFT_OUT + FITTING) {
                val value = kind.get(variant.attributes)
                if (value != kind.get(own)) flag(kind.inVariant, value)
            }
            section(FIELDS) { for (field in variant.fields.keys.sorted()) text(field, variant.fields.getValue(field)) }
            variant.symbol?.let { text(OTHER_SYMBOL, it.toString()) }
            pinMap(variant.pinMap)
        }
    }
}

internal fun YamlNode.variants(own: Attributes): Map<String, Variant> = map { node ->
    val entries = Entries(node)
    var attributes = own
    for (kind in LEFT_OUT + FITTING) entries.take(kind.inVariant)?.let { attributes = kind.set(attributes, it.flag()) }
    val fields = entries.take(FIELDS)?.map { it.text() }.orEmpty()
    val symbol = entries.take(OTHER_SYMBOL)?.libraryId()
    Variant(attributes, fields, symbol, entries.pinMap()).also { entries.finish() }
}

internal fun YamlNode.libraryId(): LibraryId = text().let { LibraryId.parse(it) ?: fail("'$it' has a sign that no symbol can have") }
