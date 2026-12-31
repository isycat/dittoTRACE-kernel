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
import dittotrace.board.fabrication.ipc.IpcSection
import dittotrace.board.fabrication.ipc.ipc2581File
import dittotrace.board.fabrication.pdf.BoardPage
import dittotrace.board.fabrication.pdf.BoardPdfOptions
import dittotrace.board.fabrication.pdf.boardPdf
import dittotrace.board.fabrication.placementFile
import dittotrace.board.fabrication.step.ModelSource
import dittotrace.board.fabrication.step.StepOptions
import dittotrace.board.fabrication.step.boardStepFile
import dittotrace.board.fabrication.testNetlistFile
import dittotrace.gerber.GerberFormat
import dittotrace.model.Layer
import dittotrace.nets.NetClassFinder
import dittotrace.schematic.pdf.SchematicPdfOptions
import dittotrace.schematic.pdf.SchematicSource
import dittotrace.schematic.pdf.schematicPdf
import java.io.File
import dittotrace.schematic.connectivity.Connectivity as SchematicConnectivity

/**
 * Writes the files that designs are made from, for `tools/compare-with-kicad.py`, which asks KiCad for them with the same options.
 * The first argument is the folder to write to, the second a file with one design on each line, by the path of its board.
 */
object Exports {
    private val stamp = ExportStamp("2026-01-01T00:00:00+00:00", "1")

    @JvmStatic
    fun main(args: Array<String>) {
        val (folder, designs) = args.map(::File)
        designs.readLines().withIndex().toList().parallelStream().forEach { (number, path) ->
            val target = File(folder, "$number")
            target.mkdirs()
            runCatching { write(path, target) }.onFailure { File(target, "failure").writeText(it.stackTraceToString()) }
        }
    }

    private fun write(path: String, target: File) {
        val design = Design(path, path.substringBeforeLast('.'))
        val rules = design.openedBoard().rules
        val facts = rules.facts
        fun save(kind: String, files: List<ExportedFile>) {
            val folder = File(target, kind).also { it.mkdirs() }
            for (file in files) File(folder, file.name).writeBytes(file.content)
        }
        val old = PlotOptions(
            GerberFormat(decimals = 5, isExtended = false, hasNets = false, hasMacros = false),
            start = StartPoint.BOARD_ORIGIN,
            showsValues = false,
            keepsSilkOffOpenings = true,
        )
        save("gerbers", gerberFiles(rules, GerberOptions(), stamp))
        save("old", gerberFiles(rules, GerberOptions(onAllLayers = listOf(Layer.EDGE_CUTS), plot = old, hasOldExtensions = true), stamp))
        save("drills", drillFiles(facts, DrillOptions(hasMap = true, hasReport = true), stamp))
        val inches =
            ExcellonFormat(isMetric = false, ExcellonFormat.Zeros.NO_TRAILING, isMirrored = true, isMerged = true, millsSlots = false)
        save("inches", drillFiles(facts, DrillOptions(inches, start = StartPoint.BOARD_ORIGIN), stamp))
        save("drawn", drillFiles(facts, DrillOptions(excellon = null, listsMaskedVias = true), stamp))
        val all = PlacementChoice(withoutUnfitted = false)
        save(
            "places",
            listOf(
                placementFile(facts, PlacementOptions(all), stamp),
                placementFile(facts, PlacementOptions(PlacementChoice(onlySurface = true), isTable = false, isMetric = false), stamp),
            ) + gerberPlacementFiles(rules, PlacementOptions(all), hasOutline = true, stamp),
        )
        save("ipc", listOf(ipc2581File(rules, IpcOptions(sections = IpcSection.entries.toSet()), stamp)))
        save("ipcb", listOf(ipc2581File(rules, IpcOptions(isRevisionB = true, isMetric = false), stamp)))
        save("nets", listOf(testNetlistFile(facts)))
        val models = ModelSource { model -> design.file(model.replace("\${KIPRJMOD}", File(path).parent.orEmpty())) }
        save("step", listOf(boardStepFile(rules, StepOptions(), stamp, models).file))
        val whole = StepOptions(hasParts = false, hasViaHoles = true, copper = StepOptions.Copper.ALL, hasPrint = true, hasMask = true)
        save("solid", listOf(boardStepFile(rules, whole, stamp).file))
        val layers = BoardPage.each(facts.board, mirrorsBack = true)
        val pages = BoardPdfOptions(layers, listOf(Layer.EDGE_CUTS), hasDrillMaps = true, hasStack = true)
        save("layers", listOfNotNull(boardPdf(rules, pages, stamp)))
        if (design.file(design.schematicPath) != null) save("sheets", listOf(ExportedFile("sheets.pdf", sheets(design))))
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
