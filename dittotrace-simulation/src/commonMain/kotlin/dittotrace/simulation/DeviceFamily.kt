package dittotrace.simulation

import dittotrace.simulation.ParameterGroup.FLAGS
import dittotrace.simulation.ParameterGroup.GEOMETRY
import dittotrace.simulation.ParameterGroup.PRINCIPAL

/** The devices that ngspice models with equations of their own. A pin in angle brackets may be missing. */
internal enum class DeviceFamily {
    DIODE,
    BJT,
    VBIC,
    HICUM2,
    JFET,
    JFET2,
    MES,
    MESA,
    HFET1,
    HFET2,
    VDMOS,
    MOS1,
    MOS2,
    MOS3,
    BSIM1,
    BSIM2,
    MOS6,
    BSIM3,
    MOS9,
    B4SOI,
    BSIM4,
    B3SOIFD,
    B3SOIDD,
    B3SOIPD,
    HISIM2,
    HISIMHV1,
    HISIMHV2,
    ;

    private val lines by lazy { DEVICES[ordinal].joinToString("\n").split('\n') }
    private val parameters by lazy { lines.drop(1).map(::parameter) }

    val pins: List<String> get() = lines[0].split('\t')[1].split(' ')
    val modelParameters: List<Parameter> by lazy { parameters.filterIndexed { i, _ -> lines[i + 1][0] == 'm' } }
    val itemParameters: List<Parameter> by lazy { parameters.filterIndexed { i, _ -> lines[i + 1][0] == 'i' } }

    /** The parameters a part can set: of its own only the size and the switches, and all of its model. */
    val table: ParameterTable by lazy { ParameterTable(itemParameters.filter { it.group in OFFERED } + modelParameters) }

    private fun parameter(line: String): Parameter {
        val cells = line.split('\t')
        val marks = cells[0]
        return Parameter(
            name = cells[1],
            kind = ParameterKind.entries[KINDS.indexOf(marks[KIND])],
            unit = cells.getOrElse(UNIT) { "" },
            default = cells.getOrElse(DEFAULT) { "" },
            description = cells.getOrElse(DESCRIPTION) { "" },
            group = ParameterGroup.entries[GROUPS.indexOf(marks[GROUP])],
            id = cells[2].toInt(),
            isOnItem = marks[ON_ITEM] == 'i',
            isOnlyRead = marks[1] == '>',
        )
    }

    private companion object {
        val OFFERED = setOf(PRINCIPAL, GEOMETRY, FLAGS)
        const val KINDS = "bifcsv"
        const val GROUPS = "pgadctnqlsxfwio"
        const val KIND = 2
        const val GROUP = 3
        const val ON_ITEM = 4
        const val UNIT = 3
        const val DEFAULT = 4
        const val DESCRIPTION = 5
    }
}
