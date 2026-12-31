package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.files.limitedTo
import dittotrace.board.files.writeBoard
import dittotrace.board.project.BoardDefaults
import dittotrace.board.rules.EqualLengthRules
import dittotrace.board.rules.ruleFileForKicad10
import dittotrace.board.sync.BoardScope
import dittotrace.files.Json
import dittotrace.files.KicadFormat
import dittotrace.files.format
import dittotrace.files.netClasses
import dittotrace.nets.NetClassFinder
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.TopSheetFile
import dittotrace.schematic.files.saveSheet
import dittotrace.schematic.files.withSchematicExclusions
import dittotrace.schematic.files.withTopSheets

/** What a project becomes as files of KiCad. */
class ExportedProject(
    /** All files by their paths. The project of the first board is at the top, and each other one in a folder of its own. */
    val files: Map<String, ByteArray>,

    /** What the project says that is not in the files. */
    val notCarried: List<NotCarried>,

    /** The projects in the [files], one for each board, or a single one for a design without a board. */
    val projects: List<KicadProject>,
)

/** A project of KiCad that is made for [board], which is null for a design without one. Its project file is at the [path]. */
class KicadProject(val board: ProjectBoard?, val path: String)

private const val SETTINGS_VERSION = 3

/**
 * This as files that KiCad of the version [format], which is not older than 10, opens. KiCad has one board for each schematic, so all boards but the first become projects of their own, each
 * with a copy of the schematic and of all other files.
 */
fun Project.toKicad(format: KicadFormat = KicadFormat.KICAD_11): ExportedProject {
    val notCarried = ArrayList<NotCarried>()
    val all = LinkedHashMap<String, ByteArray>()
    val name = if ('/' !in head.name && isSafePath(head.name)) head.name else fileNameOf(head.name)
    val first = KicadExport(this, head.boards.firstOrNull(), name, format)
    all += first.files()
    notCarried += first.notCarried
    val projects = arrayListOf(first.made(folder = ""))
    for (board in head.boards.drop(1)) {
        notCarried +=
            NotCarried(board.file, "The board ${board.name} is a project of its own, with a copy of the schematic", Loss.OWN_PROJECT)
        val own = nameOf(board.file)
        val export = KicadExport(this, board, own, format)
        for ((path, bytes) in export.files()) all["$own/$path"] = bytes
        notCarried += export.notCarried
        projects += export.made("$own/")
    }
    for (board in head.boards) {
        if (board.isLocked) notCarried += NotCarried(board.file, "The board ${board.name} is not locked any more", Loss.LOCK)
        if (board.scope != BoardScope.WHOLE) {
            notCarried +=
                NotCarried(board.file, "That the board ${board.name} is only for a part or a variant of the design is not said", Loss.SCOPE)
        }
    }
    return ExportedProject(all, notCarried.distinct(), projects)
}

/** Makes the project of KiCad that has [board], and is called [name]. */
private class KicadExport(
    private val project: Project,
    private val board: ProjectBoard?,
    private val name: String,
    private val format: KicadFormat,
) {
    val notCarried = ArrayList<NotCarried>()
    private val schematic = project.loadSchematic()

    /** The paths that sheets get, by those that they have. */
    private val paths = HashMap<String, String>()

    /** What is made here, in a [folder] that ends with a `/` unless it is the top. */
    fun made(folder: String) = KicadProject(board, "$folder$name.kicad_pro")

    fun files(): Map<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        for (path in project.files.keys) if (OWN.none(path::startsWith)) files[path] = project.files.getValue(path)
        val sheets = schematic?.moved()
        if (sheets != null) files -= sheetFiles(project.head, project.files::get).keys
        files -= project.head.boards.flatMap { listOf(it.file, it.fillFile, it.cacheFile) }
        if (sheets != null) for (path in sheets.files.keys) files[path] = sheet(sheets, path)
        if (board != null) {
            files["$name.kicad_pcb"] = board(board)
            withEqualLengths(board)?.let { files["$name.kicad_dru"] = rules(board, it).encodeToByteArray() }
        }
        for (table in project.head.libraries) files[table.kind.fileName] = table.toFile()
        files["$name.kicad_pro"] = (settings(sheets).format() + "\n").encodeToByteArray()

        // What boards and sheets carry with them is in their files for KiCad.
        val named = kicadFiles(Files(files), "$name.kicad_pro").files.keys
        return files.filterKeys { !it.startsWith(FILES) || it in named }
    }

    private fun sheet(sheets: Schematic, path: String): ByteArray {
        val saved = saveSheet(sheets, path, format)
        val own = paths.entries.first { it.value == path }.key
        saved.lost.mapTo(notCarried) { NotCarried(own, it.text) }
        return saved.bytes
    }

    private fun board(board: ProjectBoard): ByteArray {
        val content = project.readBoard(board).withSheets()
        if (content.nets.table.items.any { it.isOwn }) {
            notCarried +=
                NotCarried(board.file, "Which nets are the board's own is not said", Loss.OWN_NETS)
        }
        if (content.taken.isOtherwiseOn(content)) {
            notCarried +=
                NotCarried(board.file, "What was changed on the board itself is not said", Loss.BOARD_CHANGES)
        }
        content.limitedTo(format).lost.mapTo(notCarried) { NotCarried(board.file, it.text) }
        return writeBoard(content, format)
    }

    /** The rules of [board], with those for the net classes that ask for equal lengths. */
    private fun withEqualLengths(board: ProjectBoard): String? {
        val nets = project.readBoard(board).nets.table.items.map { it.name }.filter { it.isNotEmpty() }
        val classes = netClasses(project.boardSettings(board)[NETS] as? Json.Object ?: Json.Object(emptyMap()))
        val finder = NetClassFinder(classes)
        val hasLostChain = project.readBoard(board).nets.table.items.any { net ->
            net.chain.isNotEmpty() && finder[net.name].classes.first().equalLengths.let { it.isOn && it.followsChains }
        }
        if (hasLostChain) {
            notCarried +=
                NotCarried(board.file, "That equal lengths are measured through resistors is not said", Loss.LENGTHS_THROUGH_RESISTORS)
        }
        return EqualLengthRules(classes, nets).addedTo(project.boardRules(board))
    }

    private fun rules(board: ProjectBoard, text: String): String {
        if (format == KicadFormat.KICAD_11) return text
        val older = ruleFileForKicad10(text)
        older.dropped.mapTo(notCarried) {
            NotCarried(board.file, "The rule \"$it\" is only a comment, as KiCad 10 cannot read it", Loss.RULE, it)
        }
        return older.text
    }

    /** The directory with [files], by their paths. */
    private class Files(private val files: Map<String, ByteArray>) : ProjectDirectory {
        private val names = HashMap<String, LinkedHashSet<String>>().also { all ->
            for (path in files.keys) {
                val steps = path.split('/')
                for (i in steps.indices) {
                    all.getOrPut(steps.take(i).joinToString("/")) { LinkedHashSet() } +=
                        if (i < steps.lastIndex) "${steps[i]}/" else steps[i]
                }
            }
        }

        override fun read(path: String): ByteArray? = files[path]

        override fun list(path: String): List<String> = names[path].orEmpty().toList()
    }

    private fun settings(schematic: Schematic?): Json.Object {
        val meta = Json.Object(mapOf("filename" to Json.Text("$name.kicad_pro"), "version" to Json.of(SETTINGS_VERSION)))
        var settings = (board?.let { BoardDefaults.saidForKicad(project.boardSettings(it)) } ?: project.head.settings).with("meta", meta)
        val accepted = project.head.accepted
        if (format < KicadFormat.KICAD_11) {
            val older = SettingsOfKicad10(settings)
            settings = older.settings(accepted)
            older.lost.mapTo(notCarried) { NotCarried(board?.file ?: ProjectHead.FILE, "$it are gone") }
        } else if (accepted.isNotEmpty()) {
            settings = settings.withSchematicExclusions(accepted)
        }
        return if (schematic == null) settings else settings.withTopSheets(schematic.tops.map { TopSheetFile(it.file, it.id, it.name) })
    }

    private fun newPath(path: String): String = paths.getOrPut(path) {
        val base = path.removePrefix(SCHEMATIC).substringBeforeLast('.')
        generateSequence(1) { it + 1 }.map { (if (it == 1) base else "$base-$it") + ".kicad_sch" }
            .first { new -> paths.values.none { it.equals(new, ignoreCase = true) } }
    }

    private fun Schematic.moved(): Schematic {
        // KiCad opens the schematic that is called like the project.
        tops.firstOrNull()?.let { paths[it.file] = "$name.kicad_sch" }
        files.keys.sorted().forEach(::newPath)
        return withSettings(settings.copy(project = name)).withPaths(::newPath)
    }

    /** This where parts name the files of their sheets as these are called for KiCad. */
    private fun Board.withSheets(): Board = edited {
        items.forEach { handle, item ->
            val file = (item as? Footprint)?.origin?.sheetFile?.ifEmpty { null } ?: return@forEach
            val new = paths[file] ?: paths[SCHEMATIC + file] ?: return@forEach
            if (new != file) set(handle, item.copy(origin = item.origin.copy(sheetFile = new)))
        }
    }

    private companion object {
        /** Folders whose files stand in the board and in the sheets for KiCad. */
        const val NETS = "net_settings"
        val OWN = listOf(FOOTPRINTS, SYMBOLS, CACHE)
    }
}
