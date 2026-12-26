package dittotrace.export

import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.GerberSet
import dittotrace.board.fabrication.drillFiles
import dittotrace.board.fabrication.gerberPlacementFiles
import dittotrace.board.fabrication.ipc.IpcOptions
import dittotrace.board.fabrication.ipc.ipc2581File
import dittotrace.board.fabrication.pdf.boardPdf
import dittotrace.board.fabrication.placementFile
import dittotrace.board.rules.RuleBook
import dittotrace.drawing.FontSource
import dittotrace.model.Layer
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry
import dittotrace.parts.PartsList
import dittotrace.parts.PartsSource
import dittotrace.parts.workbook
import dittotrace.schematic.pdf.SchematicSource
import dittotrace.schematic.pdf.schematicPdf
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/** A board with the schematic it is of, all as one variant has it. Without a schematic there is no parts list and no drawing of it. */
class ExportSource(val board: RuleBook, val parts: PartsSource? = null, val schematic: SchematicSource? = null)

/** What a file is for. */
enum class ExportPurpose(internal val folder: String) { FABRICATION("fabrication"), ASSEMBLY("assembly"), DRAWING("drawings") }

/** A file of a set by its [path] in the set. One that is of a single layer names that [layer]. */
class PlannedFile internal constructor(
    val path: String,
    val purpose: ExportPurpose,
    val layer: Layer?,
    internal val make: (StopSign) -> ByteArray,
)

/** How far the making of a set is: [file] was begun last, and [done] of [count] files are finished. */
class ExportStep(val file: PlannedFile, val done: Int, val count: Int)

/**
 * The files that [choice] asks for of [source]. Which they are is known at once, but only [make] makes most of them. A board that is laid
 * out for one variant has the values of that variant as its own, so it is exported without naming the variant.
 */
class ExportSet(private val source: ExportSource, private val choice: ExportChoice, private val stamp: ExportStamp) {
    private val book = source.board
    private val name = book.facts.view.texts.project.name

    val files: List<PlannedFile> = buildList {
        choice.gerbers?.let { addGerbers(it) }
        choice.drills?.let { options -> drillFiles(book.facts, options, stamp).forEach { add(it, ExportPurpose.FABRICATION) } }
        choice.ipc?.let { options -> plan("$name.xml", ExportPurpose.FABRICATION) { ipc(options, it) } }
        choice.placement?.let { add(placementFile(book.facts, it, stamp), ExportPurpose.ASSEMBLY) }
        choice.placementDrawing?.let { drawing ->
            gerberPlacementFiles(book, drawing.options, drawing.hasOutlines, stamp).forEach { add(it, ExportPurpose.ASSEMBLY) }
        }
        addPartsList()
        addDrawings()
    }

    /** Makes the files, several at once. [hears] is told of each as it is begun and as it is done, by several threads. */
    @OptIn(ExperimentalAtomicApi::class)
    fun make(stop: StopSign = StopSign.NEVER, hears: (ExportStep) -> Unit = {}): List<ExportedFile> {
        val done = AtomicInt(0)
        return mapInParallel(files.size) { i ->
            stop.check()
            val file = files[i]
            hears(ExportStep(file, done.load(), files.size))
            val content = file.make(stop)
            hears(ExportStep(file, done.incrementAndFetch(), files.size))
            ExportedFile(file.path, content)
        }
    }

    private fun MutableList<PlannedFile>.plan(name: String, purpose: ExportPurpose, layer: Layer? = null, make: (StopSign) -> ByteArray) {
        add(PlannedFile(if (choice.hasFolders) "${purpose.folder}/$name" else name, purpose, layer, make))
    }

    private fun MutableList<PlannedFile>.add(file: ExportedFile, purpose: ExportPurpose) = plan(file.name, purpose) { file.content }

    private fun MutableList<PlannedFile>.addGerbers(options: GerberOptions) {
        val set = GerberSet(book, options, stamp)
        set.layers.forEachIndexed { i, layer -> plan(set.names[i], ExportPurpose.FABRICATION, layer) { set.file(i).content } }
        set.jobFile()?.let { add(it, ExportPurpose.FABRICATION) }
    }

    private fun ipc(options: IpcOptions, stop: StopSign) = ipc2581File(book, options, stamp, stop = stop).content

    private fun MutableList<PlannedFile>.addPartsList() {
        val table = choice.parts ?: return
        val parts = source.parts ?: return
        plan("$name-parts." + if (table.isWorkbook) "xlsx" else "csv", ExportPurpose.ASSEMBLY) {
            val list = PartsList(parts, table.options)
            if (table.isWorkbook) list.workbook(table.format) else list.text(table.format).encodeToByteArray()
        }
    }

    private fun MutableList<PlannedFile>.addDrawings() {
        val sheets = source.schematic
        choice.schematicDrawing?.takeIf { sheets != null }?.let { options ->
            val program = "${stamp.application} ${stamp.version}"
            plan("$name-schematic.pdf", ExportPurpose.DRAWING) {
                checkNotNull(schematicPdf(checkNotNull(sheets), options, program, stamp.time)) { "No sheet of the schematic is wanted" }
            }
        }
        choice.boardDrawing?.takeIf { it.pages.isNotEmpty() || it.hasDrillMaps || it.hasStack }?.let { options ->
            plan("$name-board.pdf", ExportPurpose.DRAWING) { checkNotNull(boardPdf(book, options, stamp, fonts())).content }
        }
    }

    private fun fonts() = source.schematic?.fonts ?: FontSource.NONE
}

/** One ZIP file with all of [files]. */
fun zipped(files: List<ExportedFile>): ByteArray = Zip.write(files.map { ZipEntry(it.name, it.content) })

/** A name for the ZIP file of a board, as `Demoboard rev B.zip`, without characters that systems refuse. */
fun archiveName(source: ExportSource): String {
    val facts = source.board.facts
    val texts = facts.view.texts
    val revision = texts.filled(facts.board.titleBlock.revision).trim()
    val words = listOfNotNull(texts.project.name, "rev $revision".takeIf { revision.isNotEmpty() }, facts.variant.ifEmpty { null })
    return words.joinToString(" ").map { if (it in REFUSED || it < ' ') '_' else it }.joinToString("") + ".zip"
}

private const val REFUSED = "*?\"<>|\\/:"
