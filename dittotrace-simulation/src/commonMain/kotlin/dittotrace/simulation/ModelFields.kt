package dittotrace.simulation

import dittotrace.model.compareNatural

/** The names of the fields that hold a part's model. */
object ModelField {
    const val VALUE: String = "Value"
    const val REFERENCE: String = "Reference"
    const val DEVICE: String = "Sim.Device"
    const val TYPE: String = "Sim.Type"
    const val PINS: String = "Sim.Pins"
    const val PARAMETERS: String = "Sim.Params"
    const val LIBRARY: String = "Sim.Library"
    const val NAME: String = "Sim.Name"
    const val NODES: String = "Sim.NodesFormat"
    const val DECOMPOSITION: String = "Sim.Decomposition"
    const val ENABLED: String = "Sim.Enable"

    /** What the names of all of them but the value and the reference start with. */
    const val PREFIX: String = "Sim."
}

/** The text of each field that holds a part's model, by the field's name; a field with no text may be missing. */
typealias ModelFields = Map<String, String>

internal fun ModelFields.text(name: String): String = this[name].orEmpty()

/** The fields that hold this model; those that are empty are there too, so that they replace an older text. */
fun Model.toFields(): ModelFields = buildMap {
    put(ModelField.DEVICE, type.device.word)
    put(ModelField.TYPE, type.word)
    put(ModelField.ENABLED, if (isEnabled) "" else "0")
    put(ModelField.PINS, pinText())
    put(ModelField.PARAMETERS, parameterText())
    if (isInValue) put(ModelField.VALUE, ownValue(0).ifEmpty { type.device.word })
}

/** The parameters the part sets itself, as the field `Sim.Params` holds them. */
fun Model.parameterText(): String = parameters.all.indices
    .filter { i ->
        when {
            i == 0 && isInValue -> false
            ownValue(i).isEmpty() -> i == 0 && hasMainValue
            base != null && base.value(i) == ownValue(i) -> false
            else -> parameters[i].choices.isEmpty() || ownValue(i) != parameters[i].default
        }
    }.mapNotNull { parameterText(parameters[it], ownValue(it)) }
    .joinToString(" ")

private fun parameterText(parameter: Parameter, value: String): String? = when {
    parameter.group == ParameterGroup.FLAGS -> if (value == "1") parameter.plainName else null
    value.isEmpty() || value.any { it in " \"\\" } ->
        "${parameter.plainName}=\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
    else -> "${parameter.plainName}=$value"
}

/** Which pin of the symbol goes to which pin of the model, as the field `Sim.Pins` holds it. */
fun Model.pinText(): String = pins
    .filter { it.number.isNotEmpty() }
    .sortedWith { a, b -> compareNatural(a.number, b.number, ignoreCase = true) }
    .joinToString(" ") { "${it.number}=${it.name}" }

/** Reads the text of the fields into this model, whose symbol has the pins [numbers]. */
internal fun Model.read(fields: ModelFields, numbers: List<String>) {
    if (fields.text(ModelField.ENABLED).firstOrNull()?.lowercaseChar() in listOf('n', 'f', '0')) isEnabled = false
    joinInOrder(numbers)
    readPins(fields.text(ModelField.PINS))
    if (!readParameters(fields.text(ModelField.PARAMETERS))) readValue(fields.text(ModelField.VALUE))
}

/** Joins pins as [text], the field `Sim.Pins`, says: `symbol pin=model pin` for each. */
internal fun Model.readPins(text: String) {
    val pairs =
        text.split(SPACES).filter { it.isNotEmpty() }.map { pair ->
            val split = pair.indexOf('=')
            if (split <= 0 || split == pair.length - 1) throw ModelProblem("${ModelField.PINS}: '$pair' does not join two pins")
            pair.substring(split + 1) to pair.substring(0, split)
        }
    for ((name, number) in pairs) join(name, number)
}

/** Sets parameters as [text], the field `Sim.Params`, says; false where the main value must come from the symbol's value. */
internal fun Model.readParameters(text: String): Boolean {
    val pairs = ParameterReader(text).read()
    for ((name, value) in pairs) setValue(name, value)
    val main = parameters.all.firstOrNull()?.name
    return !hasMainValue || shape == ModelShape.SOURCE || pairs.any { it.first.equals(main, ignoreCase = true) }
}

private fun Model.readValue(text: String) {
    val value = text.trim { it in SPACE_CHARACTERS }
    if (value !in PASSIVE_LETTERS) {
        if (!isQuantity(value)) throw ModelProblem("${ModelField.VALUE}: '$value' is not a number")
        if (value.isNotEmpty()) setValue(0, value)
    }
    keepInValue(true)
}

private const val SPACE_CHARACTERS = " \t\n\r\u000b\u000c"
private val SPACES = Regex("[$SPACE_CHARACTERS]")
private val PASSIVE_LETTERS = listOf("R", "C", "L", "V", "I")

/** Reads `name=value` pairs, where a value with spaces stands in quotes, and the names of switches that are on. */
private class ParameterReader(private val text: String) {
    private var at = 0

    fun read(): List<Pair<String, String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        skipSpaces()
        while (at < text.length) {
            if (pairs.isNotEmpty() && text[at - 1] !in SPACE_CHARACTERS) problem("a space")
            pairs += pair()
            skipSpaces()
        }
        return pairs
    }

    private fun pair(): Pair<String, String> {
        val name = name()
        val end = at
        skipSpaces()
        val hasValue = at < text.length && text[at] == '='
        if (!hasValue && SWITCHES.any { it.equals(name, ignoreCase = true) }) {
            at = end
            return name to "1"
        }
        if (name.isEmpty()) problem("parameter=value pairs")
        if (!hasValue) problem("'='")
        at++
        skipSpaces()
        return name to (quoted() ?: plain())
    }

    private fun name(): String {
        val start = at
        fun isOfName(c: Char) = c == '_' || c.isAsciiLetter() || (at > start && c in '0'..'9')
        while (at < text.length && isOfName(text[at])) at++
        return text.substring(start, at)
    }

    private fun quoted(): String? {
        if (at >= text.length || text[at] != '"') return null
        val value = StringBuilder()
        var i = at + 1
        while (i < text.length && text[i] != '"') {
            if (text[i] == '\\' && i + 1 < text.length && text[i + 1] in "\"\\") i++
            value.append(text[i++])
        }
        if (i == text.length) return null
        at = i + 1
        return value.toString()
    }

    private fun plain(): String {
        val start = at
        while (at < text.length && text[at] !in SPACE_CHARACTERS) at++
        if (at == start) problem("a value")
        return text.substring(start, at)
    }

    private fun skipSpaces() {
        while (at < text.length && text[at] in SPACE_CHARACTERS) at++
    }

    private fun problem(wanted: String): Nothing = throw ModelProblem("${ModelField.PARAMETERS}: expected $wanted at character ${at + 1}")

    private companion object {
        val SWITCHES = listOf("off", "thermal", "xpart")
    }
}

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
