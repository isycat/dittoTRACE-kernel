package dittotrace.export

import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.ExcellonFormat
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.PlotOptions
import dittotrace.board.fabrication.StartPoint
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.gerber.GerberFormat
import dittotrace.parts.AssemblyHouse
import dittotrace.syntax.SyntaxError

/** Settings for an export under a name. */
data class ExportPreset(val name: String, val settings: ExportSettings) {
    /** Whether it comes with the program, and so can be neither changed nor renamed nor removed. */
    val isShipped: Boolean get() = SHIPPED.any { it.name == name }

    companion object {
        /** All that is needed to make a board and to fit its parts, for whoever does so. */
        val DITTOTRACE: ExportPreset = ExportPreset("dittoTRACE", ExportSettings())

        private val FOR_ORDER =
            setOf(ExportKind.GERBERS, ExportKind.DRILLS, ExportKind.TEST_NETLIST, ExportKind.PARTS_LIST, ExportKind.PLACEMENT)

        /**
         * As JLCPCB's guides for KiCad 9 and for assembly ask. Slots are drilled there and not milled. It is called after the parts it fits, as
         * JLCPCB does not let programs that use its API carry its name.
         */
        val JLCPCB: ExportPreset = AssemblyHouse.JLCPCB.preset(
            ExportSettings(
                gerbers = GerberOptions(hasOldExtensions = true),
                drills = DrillOptions(ExcellonFormat(millsSlots = false)),
            ),
            name = "LCSC parts",
        )

        /**
         * As PCBWay's guides for KiCad 8 and 9 show, both of which leave the commands of the X2 format out. It takes plated and bare holes in
         * one file or in two.
         */
        val PCBWAY: ExportPreset = AssemblyHouse.PCBWAY.preset(
            ExportSettings(
                start = StartPoint.BOARD_ORIGIN,
                gerbers = GerberOptions(plot = PlotOptions(GerberFormat(isExtended = false), keepsSilkOffOpenings = true)),
            ),
        )

        val SHIPPED: List<ExportPreset> = listOf(DITTOTRACE, JLCPCB, PCBWAY)

        /** The one for [house], or what suits any where it has none. */
        fun of(house: AssemblyHouse): ExportPreset = SHIPPED.find { it.settings.house == house } ?: house.preset(ExportSettings())

        private fun AssemblyHouse.preset(settings: ExportSettings, name: String = this.name) =
            ExportPreset(name, settings.copy(files = FOR_ORDER, house = this, parts = PartsTable(parts), placement = placement()))
    }
}

/** The presets that come with the program, and those of a person, which can be kept as a text. */
class ExportPresets private constructor(
    val own: List<ExportPreset>,
    /** Presets by name that this version cannot read, as they are in the file. */
    private val unread: Map<String, Json>,
) {
    constructor() : this(emptyList(), emptyMap())

    val all: List<ExportPreset> get() = ExportPreset.SHIPPED + own

    /** The names of presets that cannot be used, as a newer version has written them or the file is damaged. They stay in it. */
    val unreadable: List<String> get() = unread.keys.toList()

    /** What keeps a preset from having a name. */
    enum class NameProblem { EMPTY, TAKEN }

    operator fun get(name: String): ExportPreset? = all.find { it.name == name }

    /** What keeps [name] from being given to the preset that is now called [current], or to a new one. Capitals do not tell names apart. */
    fun nameProblem(name: String, current: String? = null): NameProblem? {
        val wanted = name.trim()
        val others = (all.map { it.name } + unread.keys) - setOfNotNull(current)
        return when {
            wanted.isEmpty() -> NameProblem.EMPTY
            others.any { it.equals(wanted, ignoreCase = true) } -> NameProblem.TAKEN
            else -> null
        }
    }

    /** A name for a copy of the preset called [name], as `PCBWay 2`. */
    fun nameForCopy(name: String): String {
        val stem = name.trim().replace(NUMBER, "").ifEmpty { "Preset" }
        return generateSequence(2) { it + 1 }.map { "$stem $it" }.first { nameProblem(it) == null }
    }

    /** These with [settings] as a further preset of one's own. */
    fun withNew(name: String, settings: ExportSettings): ExportPresets {
        checkName(name)
        return ExportPresets(own + ExportPreset(name.trim(), settings), unread)
    }

    /** These with other [settings] in the preset called [name], which has to be one's own. */
    fun withChanged(name: String, settings: ExportSettings): ExportPresets = with(name) { it.copy(settings = settings) }

    fun withRenamed(name: String, to: String): ExportPresets {
        checkName(to, name)
        return with(name) { it.copy(name = to.trim()) }
    }

    /** These without the one called [name], which has to be one's own or one that is [unreadable]. */
    fun without(name: String): ExportPresets {
        if (name in unread) return ExportPresets(own, unread - name)
        return ExportPresets(own - ownOne(name), unread)
    }

    private fun with(name: String, change: (ExportPreset) -> ExportPreset): ExportPresets {
        val changed = ownOne(name)
        return ExportPresets(own.map { if (it == changed) change(it) else it }, unread)
    }

    private fun ownOne(name: String) = requireNotNull(own.find { it.name == name }) { "No preset of one's own is called $name" }

    private fun checkName(name: String, current: String? = null) {
        val problem = nameProblem(name, current)
        require(problem == null) { "A preset cannot be called '$name': $problem" }
    }

    /** The presets of one's own as a file. */
    fun write(): String {
        val written = own.associate { it.name to it.settings.toJson() } + unread
        val presets = written.map { (name, settings) -> Json.Object(mapOf(NAME to Json.Text(name), SETTINGS to settings)) }
        return Json.Object(mapOf(PRESETS to Json.Array(presets))).format(isSorted = false) + "\n"
    }

    companion object {
        private const val PRESETS = "export presets"
        private const val NAME = "name"
        private const val SETTINGS = "settings"
        private val NUMBER = Regex(" [0-9]+$")

        /**
         * Reads what [write] has made. One that has a name that is taken, as by a preset that a newer version ships, gets another. Null where
         * [text] is no such file.
         */
        fun read(text: String): ExportPresets? {
            val file = try {
                Json.parse(text) as? Json.Object
            } catch (_: SyntaxError) {
                null
            }
            val presets = file?.members[PRESETS] as? Json.Array ?: return null
            return presets.items.fold(ExportPresets()) { read, item -> read.withRead(item as? Json.Object ?: return null) }
        }

        private fun ExportPresets.withRead(preset: Json.Object): ExportPresets {
            val written = (preset.members[NAME] as? Json.Text)?.value?.trim().orEmpty()
            val name = if (nameProblem(written) == null) written else nameForCopy(written)
            val json = preset.members[SETTINGS] ?: Json.Null
            val settings = ExportSettings.of(json) ?: return ExportPresets(own, unread + (name to json))
            return withNew(name, settings)
        }
    }
}
