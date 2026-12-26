package dittotrace.bench

import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.BoardSurroundings
import dittotrace.board.files.writeBoard
import dittotrace.board.zones.ZoneFiller
import dittotrace.files.Json
import dittotrace.files.usualDrawingSheet
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.schematic.checks.SchematicChecks
import dittotrace.schematic.files.checkSettings
import dittotrace.schematic.files.saveSchematic
import java.io.File
import dittotrace.schematic.connectivity.Connectivity as SchematicConnectivity

/**
 * Writes what the kernel makes of designs, for `tools/compare-with-kicad.py` to hold against what KiCad makes of them. The first
 * argument is the folder to write to, the second a file with one design on each line, by the path of its board or schematic.
 */
object Results {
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
        if (path.endsWith("_pcb")) writeBoardResults(design, target) else writeSchematicResults(design, target)
    }

    private fun writeBoardResults(design: Design, target: File) {
        File(target, "saved").writeBytes(writeBoard(design.board()))
        val opened = design.openedBoard()
        val report = BoardReport.of(opened.rules, BoardSurroundings(usualDrawingSheet()))
        val found = report.violations.filter { it.severity != Severity.IGNORED }
        File(target, "findings").writeText(found.joinToString("\n") { finding(it.check.key, it.ids) })
        File(target, "filled").writeBytes(writeBoard(ZoneFiller(opened.rules).fill().board))
    }

    private fun writeSchematicResults(design: Design, target: File) {
        val schematic = design.schematic()
        val name = design.schematicPath.substringAfterLast('/')
        File(target, "saved").writeBytes(saveSchematic(schematic).entries.first { it.key.endsWith(name) }.value)
        val project = design.file(design.schematicPath.replace(".kicad_sch", ".kicad_pro"))
        val settings = checkSettings(project?.let { Json.parse(it.decodeToString()) as Json.Object } ?: Json.Object(emptyMap()))
        val nets = SchematicConnectivity(StillWorld).update(schematic, "")
        val found = SchematicChecks(StillWorld).check(schematic, nets, settings, "")
        File(target, "findings").writeText(found.joinToString("\n") { finding(it.check.key, it.items) })
    }

    private fun finding(check: String, items: Collection<Uuid>) =
        "$check\t${items.map { it.toString().lowercase() }.sorted().joinToString(",")}"
}
