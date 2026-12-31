package dittotrace.simulation

/** What SPICE's line for a source holds after its nets: its DC value, its time function, and its AC and port values. */
internal fun sourceValue(model: Model): String {
    val type = model.type
    val text = StringBuilder()
    val dc = model.spice("dc")
    val ac = model.spice("ac")
    // SPICE knows one DC value, for the offset of a function as well as for a DC run.
    if (dc.isNotEmpty()) text.append("DC $dc ")
    when {
        type == ModelType.V || type == ModelType.I -> Unit
        type.function.isNotEmpty() -> text.append("${type.function}( ${functionArguments(model, ac.isNotEmpty())}) ")
        type.device == ModelDevice.E || type.device == ModelDevice.G -> text.append("${model.spice("gain").ifEmpty { "1.0" }} ")
        else -> text.append("${model.spice("control").ifEmpty { "V?" }} ${model.spice("gain").ifEmpty { "1.0" }} ")
    }
    if (ac.isNotEmpty()) text.append("AC $ac ${model.spice("ph")} ")
    val hasValue = text.isNotEmpty()
    val port = model.spice("portnum")
    if (port.isNotEmpty()) {
        text.append("portnum $port ")
        model.spice("z0").let { if (it.isNotEmpty()) text.append("z0 $it ") }
    }
    return if (hasValue) text.toString() else spiceQuantity(model.value(0))
}

private fun Model.spice(name: String): String = spiceQuantity(value(name).orEmpty())

private fun functionArguments(model: Model, hasAc: Boolean): String {
    val word = model.type.word
    fun values(vararg named: String) = named.joinToString("") { "${argument(model, it)} " }
    return when (word) {
        "PWL" -> pointList(model.value(0))
        "WHITENOISE" -> "${values("rms", "dt")}0 0 0 0 0 "
        "PINKNOISE" -> "0 ${values("dt", "slope", "rms")}0 0 0 "
        "BURSTNOISE" -> "0 0 0 0 ${values("ampl", "tcapt", "temit")}"
        "RANDUNIFORM" -> "1 ${values("ts", "td", "range", "offset")}"
        "RANDGAUSSIAN" -> "2 ${values("ts", "td", "stddev", "mean")}"
        "RANDEXP" -> "3 ${values("ts", "td", "mean", "offset")}"
        "RANDPOISSON" -> "4 ${values("ts", "td", "lambda", "offset")}"
        else -> {
            val given =
                model.parameters.all.indices
                    .filter { !hasAc || model.parameters[it].name !in listOf("ac", "ph") }
                    .map { spiceQuantity(model.value(it)) }
                    .filter { it.isNotEmpty() }
                    .joinToString("") { "$it " }
            given + if (isSinglePulse(model)) SINGLE_PULSE else ""
        }
    }
}

/** An argument of a noise function: the parameter's value, or what the function takes for none. */
private fun argument(model: Model, name: String): String {
    val given = model.spice(name)
    val isOne = name in listOf("range", "stddev", "lambda") || (name == "mean" && model.type.word == "RANDEXP")
    return given.ifEmpty { if (isOne) "1" else "0" }
}

/** ngspice repeats a pulse without a period, which has to be told to come once. */
private fun isSinglePulse(model: Model) = model.type.word == "PULSE" && model.spice("per").isEmpty() && model.spice("np").isEmpty()

/** No period of its own, and one pulse. */
private const val SINGLE_PULSE = "0 1 "

/** The times and values of a piecewise linear source in SPICE's notation. An expression in braces may hold spaces. */
internal fun pointList(text: String): String {
    val result = StringBuilder()
    var at = 0
    while (at < text.length) {
        if (text[at].isWhitespace()) {
            at++
            continue
        }
        val start = at
        var depth = 0
        while (at < text.length && (depth > 0 || !text[at].isWhitespace())) {
            if (text[at] == '{') {
                depth++
            } else if (text[at] == '}' && depth > 0) {
                depth--
            }
            at++
        }
        val word = text.substring(start, at)
        result.append(if (word[0] == '{') spiceExpression(word) else spiceQuantity(word)).append(' ')
    }
    return result.toString()
}

/** [text] with its numbers in SPICE's notation; names and operators stay. */
private fun spiceExpression(text: String): String {
    val result = StringBuilder()
    var at = 0
    while (at < text.length) {
        val isInWord = at > 0 && (text[at - 1].isAsciiLetter() || text[at - 1] == '_' || text[at - 1] in '0'..'9')
        val end = if (isInWord) at else numberEnd(text, at)
        if (end == at) {
            result.append(text[at++])
        } else {
            result.append(spiceQuantity(text.substring(at, end)))
            at = end
        }
    }
    return result.toString()
}

private val NUMBER = Regex("""(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?(?:[afpnumkKMGTPE](?![A-Za-z]))?""")

private fun numberEnd(text: String, at: Int): Int = NUMBER.matchAt(text, at)?.let { it.range.last + 1 } ?: at
