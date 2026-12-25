package dittotrace.schematic.simulation

import dittotrace.schematic.LabelShape
import dittotrace.simulation.RepeatedModel

/** What SPICE is asked to do besides reading the circuit. */
data class SpiceRequests(
    val savesVoltages: Boolean = false,
    val savesCurrents: Boolean = false,
    val savesPowers: Boolean = false,

    /** Whether the commands on the sheets that start a simulation are kept. */
    val hasCommands: Boolean = false,
)

/** The circuit as SPICE reads it. [includePath] is the path that a library of [Circuit.includes] has where it is read. */
fun Circuit.toSpice(requests: SpiceRequests = SpiceRequests(), includePath: (String) -> String = { it }): String =
    ".title KiCad schematic\n${body(requests, includePath)}.end\n"

/** The circuit as a subcircuit of SPICE with this [name], to use in others. */
fun Circuit.toSubcircuit(name: String, requests: SpiceRequests = SpiceRequests(), includePath: (String) -> String = { it }): String {
    val head = StringBuilder("*\n\n.subckt $name\n")
    for (port in ports) head.append("+       ${port.name} ; ${word(port.direction)}\n")
    return "$head\n\n${body(requests, includePath)}\n.ends\n"
}

private fun word(direction: LabelShape) = when (direction) {
    LabelShape.INPUT -> "input"
    LabelShape.OUTPUT -> "output"
    LabelShape.BIDIRECTIONAL -> "inout"
    LabelShape.TRI_STATE -> "tristate"
    else -> "passive"
}

private fun Circuit.body(requests: SpiceRequests, includePath: (String) -> String): String = buildString {
    for (include in includes) append(".include \"${includePath(include)}\"\n")
    val simulated = items.filter { it.model.isEnabled }
    val defined = HashSet<String>()
    for (item in simulated) if (item.model !is RepeatedModel || defined.add(item.modelName)) append(item.modelLines())
    if (items.isNotEmpty()) append(directives(requests))
    for (item in simulated) append(item.itemLines())
}

private fun Circuit.directives(requests: SpiceRequests): String = buildString {
    if (requests.savesVoltages) append(".save all\n")
    if (requests.savesCurrents) append(".probe alli\n")
    // ngspice cannot measure the power of its code models, whose names start with A.
    val measured = if (requests.savesPowers) items.filter { it.model.pins.size >= 2 && !it.name.startsWith('A') } else emptyList()
    for (item in measured) append(".probe p(${item.name})\n")
    for (directive in directives) if (requests.hasCommands || !isCommand(directive)) append(directive).append('\n')
}
