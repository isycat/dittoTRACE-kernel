package dittotrace.simulation

/**
 * What a schematic says about a symbol's model: the letters its reference starts with, its fields, and the numbers of its
 * pins, those of the placed unit in [ownPins] and those of all units in [allPins].
 */
class ModelInput(val prefix: String, val fields: ModelFields, val ownPins: List<String>, val allPins: List<String>)

/**
 * The fields of a passive part or a plain source whose value says it all, such as 10k for a resistor; null where the fields
 * do not leave it to the value.
 */
internal fun inferredFields(input: ModelInput): ModelFields? {
    val fields = input.fields
    if (input.ownPins.size != 2) return null
    val device = fields.text(ModelField.DEVICE)
    val type = fields.text(ModelField.TYPE)
    val letter = input.prefix.take(1)
    val hasOnlyValue = device.isEmpty() && type.isEmpty() && fields.text(ModelField.VALUE).isNotEmpty()
    val hasLibrary = fields.text(ModelField.LIBRARY).isNotEmpty() || fields.text(ModelField.NAME).isNotEmpty()
    val isPassive = (device in PASSIVE && type.isEmpty()) || (hasOnlyValue && !hasLibrary && letter in PASSIVE)
    val isSource = (device in SOURCES && (type.isEmpty() || type == DC)) || (hasOnlyValue && letter in SOURCES)
    val inferred = (
        if (isPassive) {
            passive(input, letter)
        } else if (isSource) {
            source(input)
        } else {
            null
        }
        ) ?: return null
    return fields +
        inferred +
        mapOf(
            ModelField.DEVICE to device.ifEmpty { letter },
            ModelField.PINS to fields.text(ModelField.PINS).ifEmpty { "${input.ownPins[0]}=+ ${input.ownPins[1]}=-" },
        )
}

private fun passive(input: ModelInput, letter: String): ModelFields? {
    if (input.fields.text(ModelField.PARAMETERS).isNotEmpty()) return emptyMap()
    val value = input.fields.text(ModelField.VALUE)
    val name = letter.lowercase()
    val match = PASSIVE_VALUE.matchEntire(value)
    if (match == null) return mapOf(ModelField.TYPE to "=", ModelField.PARAMETERS to "$name=\"$value\"")
    return mapOf(ModelField.PARAMETERS to "$name=\"${numberOf(match) ?: return null}\"")
}

private fun source(input: ModelInput): ModelFields? {
    val value = input.fields.text(ModelField.VALUE)
    val typed = mapOf(ModelField.TYPE to DC)
    if (value.isEmpty()) return typed
    val isAc = value.startsWith("AC ")
    val number = if (isAc || value.startsWith("DC ")) value.substring("DC ".length) else value
    val match = SOURCE_VALUE.matchEntire(number)
    val shown = if (match == null) number else numberOf(match) ?: return null
    return typed + (ModelField.PARAMETERS to "${if (isAc) "ac" else "dc"}=\"$shown\" ${input.fields.text(ModelField.PARAMETERS)}")
}

/** The number in a value such as `4k7`, `4,700` or `4.7 kΩ`, in SI notation; null where its separators make no sense. */
private fun numberOf(match: MatchResult): String? {
    val (number, prefix, places) = match.destructured
    val digits = withPoint(number.replace(" ", "")) ?: return null
    val power =
        when {
            prefix in MICRO -> "u"
            prefix.equals("Meg", ignoreCase = true) -> "M"
            else -> prefix
        }
    return if ('.' in digits || places.isEmpty()) digits + power else "$digits.$places$power"
}

/**
 * [number] with a point before its places and nothing between its thousands. The last separator is a point if it is the only
 * one of its kind and the digits after it are not three, or it stands after a single 0.
 */
private fun withPoint(number: String): String? {
    var ambiguous: Char? = null
    var thousands: Char? = null
    var point: Char? = null
    var sawThousands = false
    var sawPoint = false
    var digits = 0
    for (i in number.indices.reversed()) {
        val c = number[i]
        if (c != '.' && c != ',') {
            digits++
            continue
        }
        if (point != null || thousands != null) {
            if (c == point) {
                if (sawThousands || sawPoint) return null
                sawPoint = true
            } else {
                if (digits != THOUSAND_DIGITS) return null
                sawThousands = true
            }
        } else if (ambiguous != null) {
            sawThousands = true
            if (c == ambiguous) {
                thousands = c
                point = other(c)
            } else {
                point = ambiguous
                sawPoint = true
                thousands = c
            }
        } else if ((i == 1 && number[0] == '0') || digits != THOUSAND_DIGITS) {
            point = c
            sawPoint = true
            thousands = other(c)
        } else {
            ambiguous = c
        }
        digits = 0
    }
    return number.replace((thousands ?: ',').toString(), "").replace(point ?: '.', '.')
}

private fun other(separator: Char) = if (separator == '.') ',' else '.'

private const val DC = "DC"
private const val THOUSAND_DIGITS = 3
private val PASSIVE = listOf("R", "L", "C")
private val SOURCES = listOf("V", "I")

/** The two characters that both look like the Greek letter, and its mathematical forms. */
private val MICRO = listOf("µ", "μ", "\uD835\uDECD", "\uD835\uDF07", "\uD835\uDF41")
private val PREFIXES = "([fFpPnNuUmMkKgGtT ]|[mM][eE][gG]|${MICRO.joinToString("|")})?"

/** The two characters for ohm, and its mathematical forms. */
private const val OHMS = "\u2126|\u03A9|\uD835\uDEC0|\uD835\uDEFA|\uD835\uDF6E"
private val PASSIVE_VALUE = Regex("([0-9,. ]+)$PREFIXES(?:[fFhHrR]|ohm|$OHMS)?([1-9 -]*)(?:[fFhHrR]|ohm|$OHMS)?")
private val SOURCE_VALUE = Regex("([0-9,. ]+)$PREFIXES[vVaA]?([1-9 -]*)[vVaA]?")
