package dittotrace.export

import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.fabrication.GerberOptions
import dittotrace.board.fabrication.GerberSet
import dittotrace.board.fabrication.drillFiles
import dittotrace.board.fabrication.gerberPlacementFiles
import dittotrace.board.fabrication.ipc.IpcOptions
import dittotrace.board.fabrication.ipc.ipc2581File
import dittotrace.board.fabrication.pdf.BoardPdfOptions
import dittotrace.board.fabrication.pdf.boardPdf
import dittotrace.board.fabrication.placementFile
import dittotrace.board.fabrication.step.ModelSource
import dittotrace.board.fabrication.step.StepProblem
import dittotrace.board.fabrication.step.boardStepFile
import dittotrace.board.fabrication.testNetlistFile
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.DrawnItem
import dittotrace.model.Layer
import dittotrace.model.LayerSet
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

/**
 * A board with the schematic it is of, all as one variant has it. Without a schematic there is no parts list and no drawing of it.
 * What parts look like in space comes from [models], where the board does not have it itself.
 */
class ExportSource(
    val board: RuleBook,
    val parts: PartsSource? = null,
    val schematic: SchematicSource? = null,
    val models: ModelSource = ModelSource.NONE,
)

/** What a file is for. */
enum class ExportPurpose(internal val folder: String) { FABRICATION("fabrication"), ASSEMBLY("assembly"), DRAWING("drawings"), MODEL("3d") }

/** A file of a set by its [path] in the set. One that is of a single layer names that [layer]. */
class PlannedFile internal constructor(
    val path: String,
    val purpose: ExportPurpose,
    val layer: Layer?,
    internal val make: (StopSign) -> Made,
)

/** The [content] of a file, and what could not be shown in it. */
internal class Made(val content: ByteArray, val problems: List<StepProblem> = emptyList())

/** All files of a set, and what could not be shown in the model of the board. */
class ExportResult(val files: List<ExportedFile>, val problems: List<StepProblem>)

/** The board has texts in [fonts] that are not here, so that these would be made in another one. */
class FontsMissing(val fonts: Set<String>) :
    Exception("The board has texts in fonts that are not on this computer: ${fonts.sorted().joinToString()}")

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
        choice.testNetlist?.let { options ->
            plan("$name.d356", ExportPurpose.FABRICATION) { testNetlistFile(book.facts, options).content }
        }
        choice.placement?.let { add(placementFile(book.facts, it, stamp), ExportPurpose.ASSEMBLY) }
        choice.placementDrawing?.let { drawing ->
            gerberPlacementFiles(book, drawing.options, drawing.hasOutlines, stamp).forEach { add(it, ExportPurpose.ASSEMBLY) }
        }
        addPartsList()
        addDrawings()
        choice.model?.let { options ->
            val model = { stop: StopSign -> boardStepFile(book, options, stamp, source.models, stop).run { Made(file.content, problems) } }
            add(PlannedFile(path("$name.step", ExportPurpose.MODEL), ExportPurpose.MODEL, layer = null, model))
        }
    }

    /** The fonts that are not here for texts that the board will be made with. */
    val missingFonts: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val layers = if (choice.ipc != null) LayerSet.ALL else choice.gerbers?.run { this.layers ?: LayerSet.ALL } ?: return@lazy emptySet()
        val missing = HashSet<String>()
        book.facts.view.forEach { item ->
            if (item is DrawnItem && item.isVisible && item.layers.any { it in layers }) missing += item.form.missingFonts
        }
        missing
    }

    /**
     * Makes the files, several at once. [hears] is told of each as it is begun and as it is done, by several threads. It stops with
     * [FontsMissing] before the first of them where the board would not look as designed, unless the choice says that it may.
     */
    @OptIn(ExperimentalAtomicApi::class)
    fun make(stop: StopSign = StopSign.NEVER, hears: (ExportStep) -> Unit = {}): ExportResult {
        if (!choice.takesOtherFonts && missingFonts.isNotEmpty()) throw FontsMissing(missingFonts)
        val done = AtomicInt(0)
        val made = mapInParallel(files.size) { i ->
            stop.check()
            val file = files[i]
            hears(ExportStep(file, done.load(), files.size))
            val made = file.make(stop)
            hears(ExportStep(file, done.incrementAndFetch(), files.size))
            made
        }
        return ExportResult(files.zip(made) { file, own -> ExportedFile(file.path, own.content) }, made.flatMap { it.problems })
    }

    /** Makes only [file], for a program with a single thread that has other things to do between two files. */
    fun make(file: PlannedFile, stop: StopSign = StopSign.NEVER): ExportResult {
        stop.check()
        return file.make(stop).run { ExportResult(listOf(ExportedFile(file.path, content)), problems) }
    }

    private fun path(name: String, purpose: ExportPurpose) = if (choice.hasFolders) "${purpose.folder}/$name" else name

    private fun MutableList<PlannedFile>.plan(name: String, purpose: ExportPurpose, layer: Layer? = null, make: (StopSign) -> ByteArray) {
        add(PlannedFile(path(name, purpose), purpose, layer) { Made(make(it)) })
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
        choice.boardDrawing?.let { addDrawing("$name-board.pdf", it) }
        choice.layersDrawing?.let { addDrawing("$name-layers.pdf", it) }
    }

    private fun MutableList<PlannedFile>.addDrawing(name: String, options: BoardPdfOptions) {
        if (options.pages.isEmpty() && !options.hasDrillMaps && !options.hasStack) return
        plan(name, ExportPurpose.DRAWING) { checkNotNull(boardPdf(book, options, stamp, book.facts.view.texts.fonts)).content }
    }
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
