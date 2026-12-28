package dittotrace.bench

import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.ExcellonFormat
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.PlacementChoice
import dittotrace.board.fabrication.PlacementOptions
import dittotrace.board.fabrication.PlotOptions
import dittotrace.board.fabrication.StartPoint
import dittotrace.board.fabrication.drillFiles
import dittotrace.board.fabrication.gerberFiles
import dittotrace.board.fabrication.gerberPlacementFiles
import dittotrace.board.fabrication.ipc.IpcOptions
import dittotrace.board.fabrication.ipc.ipc2581File
import dittotrace.board.fabrication.pdf.BoardPage
import dittotrace.board.fabrication.pdf.BoardPdfOptions
import dittotrace.board.fabrication.pdf.boardPdf
import dittotrace.board.fabrication.placementFile
import dittotrace.board.fabrication.step.ModelSource
import dittotrace.board.fabrication.step.StepOptions
import dittotrace.board.fabrication.step.boardStepFile
import dittotrace.board.fabrication.testNetlistFile
import dittotrace.board.rules.RuleBook
import dittotrace.gerber.GerberFormat
import dittotrace.model.Layer
import dittotrace.nets.NetClassFinder
import dittotrace.parts.PartsColumn
import dittotrace.parts.PartsList
import dittotrace.parts.PartsListOptions
import dittotrace.parts.PartsSource
import dittotrace.parts.PartsTextFormat
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.pdf.SchematicPdfOptions
import dittotrace.schematic.pdf.SchematicSource
import dittotrace.schematic.pdf.schematicPdf
import java.io.File
import dittotrace.schematic.connectivity.Connectivity as SchematicConnectivity

/**
 * Writes the files that designs are made from, for `tools/compare-with-kicad.py`, which asks KiCad for them with the same options.
 * The first argument is the folder to write to, the second a file with one design on each line, by the path of its board, and
 * those after it the kinds of file that are wanted, where not all are.
 */
object Exports {
    private val stamp = ExportStamp("2026-01-01T00:00:00+00:00", "1")

    @JvmStatic
    fun main(args: Array<String>) {
        val (folder, designs) = args.map(::File)
        val kinds = args.drop(2).toSet()
        designs.readLines().withIndex().toList().parallelStream().forEach { (number, path) ->
            val target = File(folder, "$number")
            target.mkdirs()
            runCatching { write(path, target, kinds) }.onFailure { File(target, "failure").writeText(it.stackTraceToString()) }
        }
    }

    private fun write(path: String, target: File, kinds: Set<String>) {
        val design = Design(path, path.substringBeforeLast('.'))
        val rules = design.openedBoard().rules
        val made = boardFiles(rules) + solidFiles(design, rules, File(path).parent.orEmpty()) + pages(design, rules)
        for ((kind, files) in made) {
            if (kinds.isNotEmpty() && kind !in kinds) continue
            val folder = File(target, kind).also { it.mkdirs() }
            for (file in files()) File(folder, file.name).writeBytes(file.content)
        }
    }

    private fun boardFiles(rules: RuleBook): Map<String, () -> List<ExportedFile>> {
        val facts = rules.facts
        // KiCad's command line does not mark parts that are not fitted unless it is told to.
        val plain = PlotOptions(unfitted = PlotOptions.Unfitted(isOutlined = false, isCrossedOut = false))
        val old = plain.copy(
            format = GerberFormat(decimals = 5, isExtended = false, hasNets = false, hasMacros = false),
            start = StartPoint.BOARD_ORIGIN,
            showsValues = false,
            keepsSilkOffOpenings = true,
        )
        val oldLayers = GerberOptions(onAllLayers = listOf(Layer.EDGE_CUTS), plot = old, hasOldExtensions = true)
        val drills = DrillOptions(ExcellonFormat(millsSlots = false), hasMap = true, hasReport = true)
        val inches =
            ExcellonFormat(isMetric = false, ExcellonFormat.Zeros.NO_TRAILING, isMirrored = true, isMerged = true, millsSlots = true)
        return mapOf(
            "gerbers" to { gerberFiles(rules, GerberOptions(plot = plain), stamp) },
            "old" to { gerberFiles(rules, oldLayers, stamp) },
            "drills" to { drillFiles(facts, drills, stamp) },
            "inches" to { drillFiles(facts, DrillOptions(inches, start = StartPoint.BOARD_ORIGIN), stamp) },
            "drawn" to { drillFiles(facts, DrillOptions(excellon = null, listsMaskedVias = true), stamp) },
            "places" to { placementFiles(rules) },
            "ipc" to { listOf(ipc2581File(rules, IpcOptions(), stamp)) },
            "ipcb" to { listOf(ipc2581File(rules, IpcOptions(isRevisionB = true, isMetric = false), stamp)) },
            "nets" to { listOf(testNetlistFile(facts)) },
        )
    }

    private fun placementFiles(rules: RuleBook): List<ExportedFile> {
        val all = PlacementOptions(PlacementChoice(withoutUnfitted = false))
        val surface = PlacementOptions(PlacementChoice(onlySurface = true), isTable = false, isMetric = false)
        val tables = listOf(all, surface).map { placementFile(rules.facts, it, stamp) }
        // Here KiCad always counts from the origin of the board.
        return tables + gerberPlacementFiles(rules, all.copy(start = StartPoint.BOARD_ORIGIN), hasOutline = true, stamp)
    }

    private fun solidFiles(design: Design, rules: RuleBook, folder: String): Map<String, () -> List<ExportedFile>> {
        val models = ModelSource { model -> design.file(model.replace("\${KIPRJMOD}", folder)) }
        val whole = StepOptions(hasParts = false, hasViaHoles = true, copper = StepOptions.Copper.ALL, hasPrint = true, hasMask = true)
        return mapOf(
            "step" to { listOf(boardStepFile(rules, StepOptions(), stamp, models).file) },
            "solid" to { listOf(boardStepFile(rules, whole, stamp).file) },
        )
    }

    private fun pages(design: Design, rules: RuleBook): Map<String, () -> List<ExportedFile>> {
        val layers = BoardPage.each(rules.facts.board, mirrorsBack = true)
        val pages = BoardPdfOptions(layers, listOf(Layer.EDGE_CUTS), hasDrillMaps = true, hasStack = true)
        val hasSchematic = design.file(design.schematicPath) != null
        return mapOf(
            "layers" to { listOfNotNull(boardPdf(rules, pages, stamp)) },
            "sheets" to { if (hasSchematic) listOf(ExportedFile("sheets.pdf", sheets(design))) else emptyList() },
            "parts" to { if (hasSchematic) partsLists(design) else emptyList() },
        )
    }

    private fun partsLists(design: Design): List<ExportedFile> {
        val source = PartsSource(SchematicTexts(PlacedSymbols(design.schematic(), ""), StillWorld))
        fun file(name: String, options: PartsListOptions, format: PartsTextFormat) =
            ExportedFile("$name.csv", PartsList(source, options).text(format).encodeToByteArray())
        val each = listOf(
            PartsColumn(PartsColumn.REFERENCE, "Refs"),
            PartsColumn("Value"),
            PartsColumn("Footprint"),
            PartsColumn(PartsColumn.QUANTITY, "Qty"),
            PartsColumn(PartsColumn.NOT_FITTED, "DNP"),
        )
        val alike = listOf(
            PartsColumn(PartsColumn.REFERENCE),
            PartsColumn("Value", isGrouping = true),
            PartsColumn("Footprint", isGrouping = true),
            PartsColumn(PartsColumn.QUANTITY),
            PartsColumn(PartsColumn.NOT_IN_SIMULATION),
            PartsColumn(PartsColumn.ITEM_NUMBER),
        )
        return listOf(
            file("each", PartsListOptions(each, isGrouped = false), PartsTextFormat.COMMAS),
            file("alike", PartsListOptions(alike, sortedBy = "Value"), PartsTextFormat(rangeMark = "-")),
        )
    }

    private fun sheets(design: Design): ByteArray {
        val schematic = design.schematic()
        val nets = SchematicConnectivity(StillWorld).update(schematic, "").let {
            it.facts(NetClassFinder(it.withLabelClasses(schematic.settings.netClasses)))
        }
        val source = SchematicSource(schematic, StillWorld, nets = nets)
        return checkNotNull(schematicPdf(source, SchematicPdfOptions(), "KiCad", stamp.time))
    }
}
