package dittotrace.simulation

import dittotrace.simulation.ParameterGroup.S_PARAMETERS
import dittotrace.simulation.ParameterKind.TEXT
import dittotrace.simulation.ParameterKind.WHOLE

/** The parameters of the types that need no `.model` line of a device: passive parts, sources, switches and lines. */
internal fun builtInParameters(type: ModelType): ParameterTable? = TABLES[type]

private val TABLES: Map<ModelType, ParameterTable> by lazy {
    val tables =
        mapOf(
            ModelType.R to listOf(Parameter("r", unit = "Ω", description = "Resistance")),
            ModelType.C to listOf(Parameter("c", unit = "F", description = "Capacitance")),
            ModelType.L to listOf(Parameter("l", unit = "H", description = "Inductance")),
            ModelType.R_POT to
                listOf(
                    Parameter("r", TEXT, "Ω", description = "Resistance"),
                    Parameter("pos", default = "0.5", description = "Wiper position"),
                ),
            ModelType.K to
                listOf(
                    Parameter("l1", TEXT, "(Reference)", description = "Inductor 1", isOnItem = true),
                    Parameter("l2", TEXT, "(Reference)", description = "Inductor 2", isOnItem = true),
                    Parameter("k", description = "Coupling coefficient", isOnItem = true),
                ),
            ModelType.R_BEHAVIORAL to listOf(Parameter("r", TEXT, "Ω", description = "Expression for resistance")),
            ModelType.C_BEHAVIORAL to listOf(Parameter("c", TEXT, "F", description = "Expression for capacitance")),
            ModelType.L_BEHAVIORAL to listOf(Parameter("l", TEXT, "H", description = "Expression for inductance")),
            ModelType.V_BEHAVIORAL to listOf(Parameter("v", TEXT, "V", description = "Expression for voltage")),
            ModelType.I_BEHAVIORAL to listOf(Parameter("i", TEXT, "A", description = "Expression for current")),
            ModelType.TLINE_Z0 to
                listOf(
                    Parameter("z0", unit = "Ω", description = "Characteristic impedance"),
                    Parameter("td", unit = "s", description = "Transmission delay"),
                ),
            ModelType.TLINE_RLGC to
                listOf(
                    Parameter("len", unit = "m", description = "Length"),
                    Parameter("r", unit = "Ω/m", default = "0", description = "Resistance per length"),
                    Parameter("l", unit = "H/m", default = "0", description = "Inductance per length"),
                    Parameter("g", unit = "1/(Ω m)", default = "0", description = "Conductance per length"),
                    Parameter("c", unit = "F/m", default = "0", description = "Capacitance per length"),
                ),
            ModelType.SW_V to switch("V", "voltage", "vt", "vh", "none"),
            ModelType.SW_I to switch("A", "current", "it", "ih", "1"),
            ModelType.V_VCL to listOf(gain("")),
            ModelType.V_CCL to listOf(gain("ohm"), CONTROL),
            ModelType.I_VCL to listOf(gain("S")),
            ModelType.I_CCL to listOf(gain(""), CONTROL),
            ModelType.RAWSPICE to
                listOf(
                    Parameter("type", TEXT, description = "Spice element type", isOnItem = true),
                    Parameter("model", TEXT, description = "Model name or value", isOnItem = true),
                    Parameter("lib", TEXT, description = "Library path to include", isOnItem = true),
                ),
        )
    val sources = ModelType.entries.filter { it.device == ModelDevice.V || it.device == ModelDevice.I }.filter { it.function.isNotEmpty() }
    (tables + sources.associateWith(::source)).mapValues { ParameterTable(it.value) }
}

private val CONTROL = Parameter("control", TEXT, description = "Controlling voltage source", id = 2)

private fun gain(unit: String) = Parameter("gain", unit = unit, description = "Gain", id = 1)

private fun switch(unit: String, quantity: String, threshold: String, hysteresis: String, start: String) = listOf(
    Parameter("thr", unit = unit, default = "0", description = "Threshold $quantity", modelName = threshold),
    Parameter("his", unit = unit, default = "0", description = "Hysteresis $quantity", modelName = hysteresis),
    Parameter("ron", unit = "Ω", default = "1", description = "Resistance when closed"),
    Parameter("roff", unit = "Ω", default = "1e+12", description = "Resistance when open"),
    Parameter("ic", TEXT, default = start, description = "Initial state", isOnItem = true, choices = listOf("none", "off", "on")),
)

/** The parameters of a source of voltage or current: those of its time function, then those of AC and S-parameter runs. */
private fun source(type: ModelType): List<Parameter> {
    val isVoltage = type.device == ModelDevice.V
    val unit = if (isVoltage) "V" else "A"
    val own =
        when (type.word) {
            "DC" -> listOf(Parameter("dc", unit = unit, default = "0", description = "DC value"))
            "SIN" -> sine(unit)
            "PULSE" -> pulse(unit)
            "EXP" -> exponential(unit)
            "AM" -> amplitudeModulated(unit)
            "SFFM" -> frequencyModulated(unit)
            "PWL" -> listOf(Parameter("pwl", TEXT, "s,$unit", description = "Time-${if (isVoltage) "voltage" else "current"} points"))
            "WHITENOISE" -> listOf(Parameter("rms", unit = unit, default = "0", description = "White noise RMS amplitude"), TIME_STEP)
            "PINKNOISE" ->
                listOf(
                    Parameter("rms", default = "0", description = "1/f noise RMS amplitude"),
                    Parameter("slope", default = "1", description = "1/f noise exponent"),
                    TIME_STEP,
                )
            "BURSTNOISE" ->
                listOf(
                    Parameter("ampl", unit = unit, default = "0", description = "Burst noise amplitude"),
                    Parameter("tcapt", unit = "s", default = "0", description = "Burst noise trap capture time"),
                    Parameter("temit", unit = "s", default = "0", description = "Burst noise trap emission time"),
                )
            "RANDUNIFORM" -> random(Parameter("range", unit = unit, default = "1", description = "Range"), offset(unit))
            "RANDGAUSSIAN" ->
                random(
                    Parameter("stddev", unit = unit, default = "1", description = "Standard deviation"),
                    Parameter("mean", unit = unit, default = "0", description = "Mean"),
                )
            "RANDEXP" -> random(Parameter("mean", unit = unit, default = "1", description = "Mean"), offset(unit))
            else -> random(Parameter("lambda", unit = unit, default = "1", description = "Lambda"), offset(unit))
        }
    val port =
        listOf(
            Parameter("portnum", WHOLE, description = "Port number", group = S_PARAMETERS),
            Parameter("z0", unit = "Ohm", description = "Internal impedance", group = S_PARAMETERS),
        )
    return own +
        Parameter("ac", unit = unit, default = "0", description = "AC magnitude", group = ParameterGroup.AC) +
        Parameter("ph", unit = "°", default = "0", description = "AC phase", group = ParameterGroup.AC) +
        if (isVoltage) port else emptyList()
}

private val TIME_STEP = Parameter("dt", unit = "s", default = "0", description = "Time step")
private val DELAY = Parameter("td", unit = "s", default = "0", description = "Delay")

private fun offset(unit: String) = Parameter("offset", unit = unit, default = "0", description = "Offset")

private fun random(vararg shape: Parameter) =
    listOf(Parameter("ts", unit = "s", description = "Individual voltage duration"), DELAY) + shape

private fun sine(unit: String) = listOf(
    Parameter("dc", unit = unit, description = "DC offset"),
    Parameter("ampl", unit = unit, description = "Amplitude"),
    Parameter("f", unit = "Hz", default = "1/tstop", description = "Frequency"),
    DELAY,
    Parameter("theta", unit = "1/s", default = "0", description = "Damping factor"),
    Parameter("phase", unit = "°", default = "0", description = "Phase"),
)

private fun pulse(unit: String) = listOf(
    Parameter("y1", unit = unit, description = "Initial value"),
    Parameter("y2", unit = unit, description = "Pulsed value"),
    DELAY,
    Parameter("tr", unit = "s", default = "tstep", description = "Rise time"),
    Parameter("tf", unit = "s", default = "tstep", description = "Fall time"),
    Parameter("tw", unit = "s", default = "tstop", description = "Pulse width"),
    Parameter("per", unit = "s", default = "tstop", description = "Period"),
    Parameter("np", WHOLE, description = "Number of pulses"),
)

private fun exponential(unit: String) = listOf(
    Parameter("y1", unit = unit, description = "Initial value"),
    Parameter("y2", unit = unit, description = "Pulsed value"),
    Parameter("td1", unit = "s", default = "0", description = "Rise delay time"),
    Parameter("tau1", unit = "s", default = "tstep", description = "Rise time constant"),
    Parameter("td2", unit = "s", default = "td1+tstep", description = "Fall delay time"),
    Parameter("tau2", unit = "s", default = "tstep", description = "Fall time constant"),
)

private fun amplitudeModulated(unit: String) = listOf(
    Parameter("vo", unit = unit, description = "Overall offset"),
    Parameter("vmo", unit = unit, description = "Modulation signal offset"),
    Parameter("vma", unit = unit, description = "Modulation signal amplitude"),
    Parameter("fm", unit = "Hz", default = "5/tstop", description = "Modulation signal frequency"),
    Parameter("fc", unit = "Hz", default = "500/tstop", description = "Carrier signal frequency"),
    Parameter("td", unit = "s", default = "0", description = "Overall delay"),
    Parameter("phasem", unit = "°", default = "0", description = "Modulation signal phase"),
    Parameter("phasec", unit = "°", default = "0", description = "Carrier signal phase"),
)

private fun frequencyModulated(unit: String) = listOf(
    Parameter("vo", unit = unit, description = "DC offset"),
    Parameter("va", unit = unit, description = "Amplitude"),
    Parameter("fm", unit = "Hz", default = "5/tstop", description = "Modulating frequency"),
    Parameter("mdi", description = "Modulation index"),
    Parameter("fc", unit = "Hz", default = "500/tstop", description = "Carrier frequency"),
    Parameter("phasem", unit = "°", default = "0", description = "Modulating signal phase"),
    Parameter("phasec", unit = "°", default = "0", description = "Carrier signal phase"),
)
