package dittotrace.simulation

/** A pin of a model by its [name], and the [number] of the symbol's pin it is joined to; empty for none. */
class ModelPin internal constructor(val name: String, val number: String)

/** Thrown and caught inside this module: what a model's text says that cannot be read. */
internal class ModelProblem(message: String) : Exception(message)

/** How the lines that SPICE gets for a model are made. */
internal enum class ModelShape {
    IDEAL,
    POT,
    MUTUAL,
    BEHAVIORAL,
    LINE,
    SWITCH,
    SOURCE,
    SUBCIRCUIT,
    XSPICE,
    IBIS,
    RAW,
    DEVICE,
    FALLBACK,
    REPEATED,
}

/**
 * How a circuit simulator sees one part. A model from a library is the [base] of the model of each part that uses it: a value
 * the part does not set is the base's. [code] is the text a library holds for the model.
 */
open class Model internal constructor(
    val type: ModelType,
    internal val shape: ModelShape = shapeOf(type),
    val parameters: ParameterTable = parametersOf(type, shape),
    val base: Model? = null,
    val code: String = "",
) {
    private val values = Array(parameters.size) { i -> parameters[i].run { if (choices.isEmpty()) "" else default } }
    private val joinedPins = ArrayList<ModelPin>()

    val pins: List<ModelPin> get() = joinedPins

    /** False for a part that is left out of the circuit. */
    var isEnabled: Boolean = true
        internal set

    /** Whether the first parameter stands in the symbol's value rather than among its parameters. */
    var isInValue: Boolean = false
        private set

    /** The text a library holds for the model, the base's where it has none itself. */
    val libraryCode: String get() = code.ifEmpty { base?.libraryCode.orEmpty() }

    /** The library that a model of raw SPICE code asks for; empty for none. */
    val rawLibrary: String get() = if (shape == ModelShape.RAW) value("lib").orEmpty() else ""

    /** Whether the first parameter can stand in the symbol's value. */
    val hasMainValue: Boolean
        get() =
            when (shape) {
                ModelShape.IDEAL, ModelShape.POT -> true
                ModelShape.SOURCE -> type == ModelType.V || type == ModelType.I
                else -> false
            }

    /** The parameter that a host turns to tune the part; null where none is clear. */
    val tunedParameter: Int?
        get() =
            when (shape) {
                ModelShape.IDEAL -> 0
                ModelShape.POT -> parameters.indexOf("pos")
                ModelShape.SOURCE -> if (hasMainValue) 0 else null
                else -> null
            }

    /** The value of the parameter at [index], from the base where the part does not set it; empty for the default. */
    fun value(index: Int): String = values[index].ifEmpty { base?.value(index).orEmpty() }

    /** The value of the parameter [name]; null where there is no such parameter. */
    fun value(name: String): String? = parameters.indexOf(name).let { if (it < 0) null else value(it) }

    /** What the part itself sets for the parameter at [index]. */
    fun ownValue(index: Int): String = values[index]

    internal fun keepInValue(isInValue: Boolean) {
        if (hasMainValue) this.isInValue = isInValue
    }

    internal fun setValue(name: String, text: String, notation: Notation = Notation.SI) {
        val index = parameters.indexOf(name)
        if (index < 0) throw ModelProblem("Unknown simulation model parameter '$name'")
        setValue(index, text, notation)
    }

    internal fun setValue(index: Int, text: String, notation: Notation = Notation.SI) {
        if (index !in values.indices) throw ModelProblem("The simulation model has no parameter ${index + 1}")
        val isConverted = ',' in text || (notation != Notation.SI && !isPlainNumber(text))
        val value = if (isConverted) convertNotation(text, notation, Notation.SI) else text
        if (shape == ModelShape.SOURCE && value.isNotEmpty()) fillBefore(index)
        values[index] = value
    }

    /** SPICE knows the values of a source by their order, so all that stand before one that is set need a value too. */
    private fun fillBefore(index: Int) {
        val filling = parameters[index].default.takeIf { it.toDoubleOrNull() != null } ?: "0"
        for (i in 0 until index) if (value(i).isEmpty()) values[i] = filling
    }

    internal fun addPin(pin: ModelPin) {
        joinedPins += pin
    }

    /** Joins the model's pins to the symbol's pins with these [numbers], in order. */
    internal fun joinInOrder(numbers: List<String>) {
        for ((i, name) in pinNames().withIndex()) {
            val isOptional = name.startsWith("<") && name.endsWith(">")
            if (i < numbers.size || !isOptional) joinedPins += ModelPin(name, numbers.getOrElse(i) { "" })
        }
    }

    /** Joins the model's pin [name], or the pin at that place counted from 1, to the symbol's pin [number]. */
    internal fun join(name: String, number: String) {
        if (shape == ModelShape.RAW) return joinAt(leadingNumber(name), number)
        val named = joinedPins.indexOfFirst { it.name == name }
        val index = if (named >= 0) named else leadingNumber(name) - 1
        when {
            index in joinedPins.indices -> joinedPins[index] = ModelPin(joinedPins[index].name, number)
            shape == ModelShape.FALLBACK -> joinedPins += ModelPin(name, number)
            else -> throw ModelProblem("Unknown simulation model pin '$name'")
        }
    }

    /** Joins the pin at [place], counted from 1. SPICE does not name the pins of raw code, so there are as many as are used. */
    private fun joinAt(place: Int, number: String) {
        if (place !in 1..MOST_PINS) return
        while (joinedPins.size < place) joinedPins += ModelPin("${joinedPins.size + 1}", "")
        joinedPins[place - 1] = ModelPin(joinedPins[place - 1].name, number)
    }

    private fun pinNames(): List<String> = when (if (shape == ModelShape.FALLBACK) shapeOf(type) else shape) {
        ModelShape.IDEAL, ModelShape.BEHAVIORAL -> listOf("+", "-")
        ModelShape.POT -> listOf("r0", "wiper", "r1")
        ModelShape.LINE -> listOf("1+", "1-", "2+", "2-")
        ModelShape.SWITCH -> listOf("ctrl+", "ctrl-", "no+", "no-")
        ModelShape.SOURCE ->
            if (type.device == ModelDevice.E || type.device == ModelDevice.G) listOf("+", "-", "C+", "C-") else listOf("+", "-")
        ModelShape.DEVICE -> type.family?.pins.orEmpty()
        else -> emptyList()
    }

    internal companion object {
        /** More pins than any part has: a number past it is a mistake in the text. */
        const val MOST_PINS = 100_000

        fun shapeOf(type: ModelType): ModelShape = when (type) {
            ModelType.R, ModelType.C, ModelType.L -> ModelShape.IDEAL
            ModelType.R_POT -> ModelShape.POT
            ModelType.K -> ModelShape.MUTUAL
            ModelType.R_BEHAVIORAL, ModelType.C_BEHAVIORAL, ModelType.L_BEHAVIORAL, ModelType.V_BEHAVIORAL, ModelType.I_BEHAVIORAL ->
                ModelShape.BEHAVIORAL
            ModelType.TLINE_Z0, ModelType.TLINE_RLGC -> ModelShape.LINE
            ModelType.SW_V, ModelType.SW_I -> ModelShape.SWITCH
            ModelType.SUBCKT -> ModelShape.SUBCIRCUIT
            ModelType.XSPICE -> ModelShape.XSPICE
            ModelType.IBIS_DEVICE, ModelType.IBIS_DRIVER_DC, ModelType.IBIS_DRIVER_RECT, ModelType.IBIS_DRIVER_PRBS -> ModelShape.IBIS
            ModelType.RAWSPICE -> ModelShape.RAW
            else -> if (type.family != null || type == ModelType.NONE) ModelShape.DEVICE else ModelShape.SOURCE
        }

        private fun parametersOf(type: ModelType, shape: ModelShape): ParameterTable = if (shape ==
            ModelShape.FALLBACK
        ) {
            ParameterTable.EMPTY
        } else {
            type.family?.table ?: builtInParameters(type) ?: ParameterTable.EMPTY
        }

        /** A model of raw SPICE [code], to which nothing but the pins is known. */
        fun raw(code: String): Model = Model(ModelType.RAWSPICE, code = code).apply { setValue("model", code) }

        /** A model of a part that uses the model [base]. */
        fun basedOn(base: Model): Model =
            Model(base.type, base.shape, base.parameters, base).apply { if (shape == ModelShape.SUBCIRCUIT) base.pins.forEach(::addPin) }
    }
}

/** The whole number that [text] starts with; 0 for none. */
internal fun leadingNumber(text: String): Int {
    val digits = text.trimStart()
    val sign = if (digits.startsWith("-") || digits.startsWith("+")) 1 else 0
    return digits.substring(0, sign + digits.drop(sign).takeWhile { it in '0'..'9' }.length).toIntOrNull() ?: 0
}
