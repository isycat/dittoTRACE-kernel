package dittotrace.schematic.checks

import dittotrace.model.Severity
import dittotrace.schematic.PinType
import dittotrace.schematic.SymbolParity

/** What a project says about the checks of its schematic. */
data class CheckSettings(
    val severities: Map<Check, Severity> = emptyMap(),
    val pinRules: PinRules = PinRules.USUAL,

    /** The grid that pins and wires are to be on. */
    val grid: Int = USUAL_GRID,
    val parity: SymbolParity = SymbolParity(),
    val exclusions: List<Exclusion> = emptyList(),
) {
    /**
     * A project can turn the checks of [PinRules] and of notes off, but not make them matter more or less than the rule or the
     * note says.
     */
    fun severityOf(check: Check): Severity {
        val chosen = severities[check] ?: return check.usual
        return if (check in OF_FIXED_SEVERITY && chosen != Severity.IGNORED) check.usual else chosen
    }

    internal fun isOn(check: Check) = severityOf(check) != Severity.IGNORED

    companion object {
        /** 50 thousandths of an inch. */
        const val USUAL_GRID: Int = 12700

        private val OF_FIXED_SEVERITY = setOf(Check.PIN_CONFLICT, Check.PIN_CONFLICT_WARNING, Check.NOTED_ERROR, Check.NOTED_WARNING)
    }
}

/** Which types of pins may be on a net together. */
class PinRules private constructor(private val table: List<Severity>) {
    operator fun get(a: PinType, b: PinType): Severity = table[a.ordinal * SIZE + b.ordinal]

    fun with(a: PinType, b: PinType, severity: Severity): PinRules =
        PinRules(table.toMutableList().also { it[a.ordinal * SIZE + b.ordinal] = severity })

    override fun equals(other: Any?): Boolean = other is PinRules && table == other.table

    override fun hashCode(): Int = table.hashCode()

    companion object {
        private val SIZE = PinType.entries.size

        /** By type in the order of [PinType]: `.` for pins that may meet, `w` for a warning and `e` for an error. */
        private val ROWS = listOf(
            "......w....e",
            ".e.w..w.eeee",
            "......w.w.we",
            ".w....wwewwe",
            "......w....e",
            "...........e",
            "wwwww.wwwwwe",
            "...w..w....e",
            ".ewe..w.eeee",
            ".e.w..w.e..e",
            ".eww..w.e..e",
            "eeeeeeeeeeee",
        )

        val USUAL: PinRules = PinRules(
            ROWS.flatMap { row ->
                row.map {
                    when (it) {
                        'e' -> Severity.ERROR
                        'w' -> Severity.WARNING
                        else -> Severity.IGNORED
                    }
                }
            },
        )
    }
}
