package dittotrace.export

import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.ExcellonFormat
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.PlotOptions
import dittotrace.board.fabrication.StartPoint
import dittotrace.files.Json
import dittotrace.files.Preset
import dittotrace.files.PresetKind
import dittotrace.gerber.GerberFormat
import dittotrace.parts.AssemblyHouse

/** Presets for exports. */
object ExportPresets : PresetKind<ExportSettings>() {
    override val title: String get() = "export presets"

    /** All that is needed to make a board and to fit its parts, for whoever does so. */
    val DITTOTRACE: Preset<ExportSettings> = Preset("dittoTRACE", ExportSettings())

    private val FOR_ORDER =
        setOf(ExportKind.GERBERS, ExportKind.DRILLS, ExportKind.TEST_NETLIST, ExportKind.PARTS_LIST, ExportKind.PLACEMENT)

    /**
     * As JLCPCB's guides for KiCad 9 and for assembly ask. Slots are drilled there and not milled, and
     * print is kept off pads and holes. It is called after the parts it fits, as
     * JLCPCB does not let programs that use its API carry its name.
     */
    val JLCPCB: Preset<ExportSettings> = AssemblyHouse.JLCPCB.preset(
        ExportSettings(
            gerbers = GerberOptions(hasOldExtensions = true, plot = PlotOptions(keepsSilkOffOpenings = true)),
            drills = DrillOptions(ExcellonFormat(millsSlots = false)),
        ),
        name = "LCSC parts",
    )

    /**
     * As PCBWay's guides for KiCad 8 and 9 show, both of which leave the commands of the X2 format out. It takes plated and bare holes in
     * one file or in two.
     */
    val PCBWAY: Preset<ExportSettings> = AssemblyHouse.PCBWAY.preset(
        ExportSettings(
            start = StartPoint.BOARD_ORIGIN,
            gerbers = GerberOptions(plot = PlotOptions(GerberFormat(isExtended = false), keepsSilkOffOpenings = true)),
        ),
    )

    override val shipped: List<Preset<ExportSettings>> = listOf(DITTOTRACE, JLCPCB, PCBWAY)

    /** The one for [house], or what suits any where it has none. */
    fun of(house: AssemblyHouse): Preset<ExportSettings> = shipped.find { it.settings.house == house } ?: house.preset(ExportSettings())

    override fun write(settings: ExportSettings): Json = settings.toJson()

    override fun read(json: Json): ExportSettings? = ExportSettings.of(json)

    private fun AssemblyHouse.preset(settings: ExportSettings, name: String = this.name) =
        Preset(name, settings.copy(files = FOR_ORDER, house = this, parts = PartsTable(parts), placement = placement()))
}
