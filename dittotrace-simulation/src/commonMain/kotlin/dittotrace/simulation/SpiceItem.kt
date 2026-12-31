package dittotrace.simulation

import dittotrace.syntax.formatSixDigits

/**
 * One part of a circuit: its [reference], its [model], the numbers of its pins and the net at each. [baseName] is the name
 * of the library's model it uses, and [modelName] the one its line names.
 */
class SpiceItem(
    val reference: String,
    val model: Model,
    val baseName: String = "",
    val modelName: String = "",
    val pinNumbers: List<String> = emptyList(),
    val pinNets: List<String> = emptyList(),
) {
    /** This part with another [modelName] or other nets. */
    fun with(modelName: String = this.modelName, pinNets: List<String> = this.pinNets): SpiceItem =
        SpiceItem(reference, model, baseName, modelName, pinNumbers, pinNets)

    /** The name that the part's model gets where a `.model` line has to define it, and otherwise the library's name. */
    val ownModelName: String
        get() =
            when {
                model is RepeatedModel -> model.name
                baseName.isEmpty() -> "__$reference"
                needsModelLine -> "$reference.$baseName"
                else -> baseName
            }

    /** Whether the part changes parameters of its library's model, or has none, so that SPICE needs a model of its own. */
    val needsModelLine: Boolean
        get() {
            if (model.type == ModelType.SUBCKT) return false
            val base = model.base
            if (base == null || baseName.isEmpty() || model.shape == ModelShape.SWITCH) return true
            return model.parameters.all.indices.any { i ->
                val value = model.ownValue(i)
                !model.parameters[i].isOnItem && value.isNotEmpty() && value != base.ownValue(i) &&
                    value != normalizedQuantity(quantityValue(base.ownValue(i)) ?: Double.NaN)
            }
        }

    /** The part's name in the circuit, which starts with the letter for its kind. */
    val name: String
        get() {
            val letter = if (model.shape == ModelShape.RAW) model.value(0) else model.type.item
            return if (reference.isNotEmpty() && reference.startsWith(letter)) reference else letter + reference
        }

    /** The lines that define the part's model; empty where a library does. */
    fun modelLines(): String = when (model.shape) {
        ModelShape.IDEAL, ModelShape.BEHAVIORAL, ModelShape.SOURCE, ModelShape.RAW, ModelShape.SUBCIRCUIT -> ""
        ModelShape.REPEATED -> (model as RepeatedModel).definition()
        ModelShape.POT -> potentiometer()
        ModelShape.LINE -> transmissionLine()
        else -> if (needsModelLine) parameterLines() else ""
    }

    private fun potentiometer(): String {
        val position = spiceQuantity(model.value("pos").orEmpty())
        val at = if (position.isEmpty()) "" else " position=$position"
        return ".model $modelName potentiometer( r=${spiceQuantity(model.value("r") ?: "0")}$at )\n"
    }

    private fun transmissionLine(): String {
        if (model.type == ModelType.TLINE_RLGC) {
            val values = listOf("r", "l", "g", "c", "len").joinToString(" ") { "$it=${spiceQuantity(model.value(it).orEmpty())}" }
            return ".model $modelName LTRA( $values )\n"
        }
        val impedance = quantityValue(model.value("z0").orEmpty())
        val delay = quantityValue(model.value("td").orEmpty())
        if (impedance == null || delay == null) return ".model $modelName LTRA( )\n"
        return ".model $modelName LTRA( r=0 l=${formatSixDigits(delay * impedance)} g=0 c=${formatSixDigits(delay / impedance)} len=1 )\n"
    }

    private fun parameterLines(): String {
        val type = model.type
        val start = ".model $modelName "
        val lines = StringBuilder()
        for ((i, parameter) in model.parameters.all.withIndex()) {
            if (parameter.isOnItem) continue
            val value = spiceQuantity(model.value(i))
            val name = parameter.modelName.ifEmpty { parameter.plainName }
            when {
                value.isEmpty() -> Unit
                parameter.group != ParameterGroup.FLAGS -> lines.append('+').append(" ".repeat(start.length - 1)).append("$name=$value\n")
                value == "1" -> lines.append("+$name\n")
            }
        }
        val level = if (type.isDefaultLevel || type.level.isEmpty()) "" else " level=${type.level}"
        val version = if (type.version.isEmpty()) "" else " version=${type.version}"
        val head = "${type.model}$level$version"
        return if (head.isEmpty() && lines.isEmpty()) "" else "$start$head\n$lines"
    }

    /** The lines that put the part into the circuit; empty for a passive part with no value. */
    fun itemLines(): String = when (model.shape) {
        ModelShape.IDEAL -> spiceQuantity(model.value(0)).let { if (it.isEmpty()) "" else line(it) }
        ModelShape.BEHAVIORAL -> {
            val unknown = if (model.type == ModelType.V_BEHAVIORAL) {
                "V="
            } else if (model.type == ModelType.I_BEHAVIORAL) {
                "I="
            } else {
                ""
            }
            line(unknown + spiceQuantity(model.value(0)))
        }
        ModelShape.SOURCE -> line(sourceValue(model))
        ModelShape.SWITCH ->
            when {
                model.type == ModelType.SW_V -> line(modelName)
                pinNets.size < 2 -> ""
                else -> "${pinNets[0]} ${pinNets[1]} 0\n" + line("V__$reference $modelName")
            }
        else -> line(modelName)
    }

    private fun line(value: String): String {
        val shown = if (model.shape == ModelShape.RAW || model.shape == ModelShape.MUTUAL) "" else " $value"
        return "$name${pinText()}$shown${itemParameters()}\n"
    }

    /** The model's pins in the order SPICE wants them. */
    private fun orderedPins(): List<ModelPin> = model.pins.run {
        when (model.type) {
            ModelType.SW_V -> if (size == SWITCH_PINS) listOf(this[2], this[3], this[0], this[1]) else this
            ModelType.SW_I -> if (size == SWITCH_PINS) listOf(this[2], this[3]) else this
            else -> this
        }
    }

    private fun pinText(): String {
        val pins = orderedPins()
        if (pins.isEmpty() && model.shape == ModelShape.RAW) return pinNets.joinToString("") { " $it" }
        var free = 0
        return pins.joinToString("") { pin ->
            val index = pinNumbers.indexOf(pin.number)
            if (index < 0) " NC-$reference-${free++}" else " ${pinNets[index]}"
        }
    }

    private fun itemParameters(): String {
        val text = StringBuilder()
        for ((i, parameter) in model.parameters.all.withIndex()) {
            if (!parameter.isOnItem) continue
            val value = spiceQuantity(model.value(i))
            when {
                model.shape == ModelShape.MUTUAL -> text.append(" $value")
                model.shape == ModelShape.SWITCH -> if (model.value(i) != "none") text.append(" ${model.value(i)}")
                model.shape == ModelShape.RAW -> if (parameter.name == "model") text.append(" $value")
                parameter.group == ParameterGroup.FLAGS -> if (value == "1") text.append(" ${parameter.itemWord}")
                value.isNotEmpty() -> text.append(" ${parameter.itemWord}=$value")
            }
        }
        return text.toString()
    }

    private val Parameter.itemWord: String get() = itemName.ifEmpty { name }

    /** What SPICE calls the currents of the part. */
    fun currents(): List<String> = when {
        model.shape == ModelShape.SUBCIRCUIT || model.shape == ModelShape.REPEATED ->
            if (model.pins.size == 2) listOf("I($name)") else model.pins.map { "I($name:${it.name})" }
        model.shape != ModelShape.DEVICE || model.type == ModelType.D -> listOf("I($name)")
        model.type.device in BIPOLAR -> listOf("c", "b", "e").map { "I($name:$it)" }
        model.type.family != null -> listOf("d", "g", "s").map { "I($name:$it)" }
        else -> emptyList()
    }

    /** The command that sets the tuned parameter to [value] in a running simulator; empty where there is none. */
    fun tuning(value: Double): String = when {
        model.tunedParameter == null -> ""
        model.shape == ModelShape.POT -> "altermod @$name[position]=${formatSixDigits(value)}"
        else -> "alter @$name=${formatSixDigits(value)}"
    }

    /** What a host shows as the SPICE code of the part: the model's text and the part's line. */
    fun preview(): String {
        if (model.shape == ModelShape.RAW) return itemParameters()
        val own = modelLines()
        if (model.shape != ModelShape.DEVICE && model.shape != ModelShape.FALLBACK && model.shape != ModelShape.SUBCIRCUIT) {
            return (if (own.isEmpty()) itemLines() else "$own\n${itemLines()}").trim()
        }
        val item = SpiceItem("", model, baseName, modelName, pinNumbers, pinNets).itemLines()
        return listOf(own.ifEmpty { model.libraryCode }, item).filter { it.isNotEmpty() }.joinToString("\n\n").trim()
    }

    private companion object {
        const val SWITCH_PINS = 4
        val BIPOLAR = setOf(ModelDevice.NPN, ModelDevice.PNP)
    }
}
