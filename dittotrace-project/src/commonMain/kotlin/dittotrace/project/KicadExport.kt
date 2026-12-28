package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.files.writeBoard
import dittotrace.board.sync.BoardScope
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.TopSheetFile
import dittotrace.schematic.files.saveSchematic
import dittotrace.schematic.files.withSchematicExclusions
import dittotrace.schematic.files.withTopSheets

/** What a project becomes as files of KiCad. */
class ExportedProject(
    /** All files by their paths. The project of the first board is at the top, and each other one in a folder of its own. */
    val files: Map<String, ByteArray>,

    /** What the project says that is not in the files. */
    val notCarried: List<NotCarried>,
)

private const val SETTINGS_VERSION = 3

/**
 * This as files that KiCad opens. KiCad has one board for each schematic, so all boards but the first become projects of their own, each
 * with a copy of the schematic and of all other files.
 */
fun Project.toKicad(): ExportedProject {
    val notCarried = ArrayList<NotCarried>()
    val all = LinkedHashMap<String, ByteArray>()
    val name = if ('/' !in head.name && isSafePath(head.name)) head.name else fileNameOf(head.name)
    all += KicadExport(this, head.boards.firstOrNull(), name).files()
    for (board in head.boards.drop(1)) {
        notCarried += NotCarried(board.file, "The board ${board.name} is a project of its own, with a copy of the schematic")
        val own = nameOf(board.file)
        for ((path, bytes) in KicadExport(this, board, own).files()) all["$own/$path"] = bytes
    }
    for (board in head.boards) {
        if (board.isLocked) notCarried += NotCarried(board.file, "The board ${board.name} is not locked any more")
        if (board.scope != BoardScope.WHOLE) {
            notCarried += NotCarried(board.file, "That the board ${board.name} is only for a part or a variant of the design is not said")
        }
    }
    return ExportedProject(all, notCarried)
}

/** Makes the project of KiCad that has [board], and is called [name]. */
private class KicadExport(private val project: Project, private val board: ProjectBoard?, private val name: String) {
    private val schematic = project.loadSchematic()

    /** The paths that sheets get, by those that they have. */
    private val paths = HashMap<String, String>()

    fun files(): Map<String, ByteArray> {
        val files = LinkedHashMap(project.files.filterKeys { path -> OWN.none(path::startsWith) })
        val sheets = schematic?.moved()
        if (sheets != null) files -= sheetFiles(project.head, project.files::get).keys
        files -= project.head.boards.flatMap { listOf(it.file, it.fillFile, it.cacheFile) }
        if (sheets != null) files += saveSchematic(sheets)
        if (board != null) {
            files["$name.kicad_pcb"] = writeBoard(project.readBoard(board).withSheets())
            project.boardRules(board)?.let { files["$name.kicad_dru"] = it.encodeToByteArray() }
        }
        for (table in project.head.libraries) files[table.kind.fileName] = table.toFile()
        files["$name.kicad_pro"] = (settings(sheets).format() + "\n").encodeToByteArray()

        // What boards and sheets carry with them is in their files for KiCad.
        val named = kicadFiles(Files(files), "$name.kicad_pro").files.keys
        return files.filterKeys { !it.startsWith(FILES) || it in named }
    }

    /** The directory with [files], by their paths. */
    private class Files(private val files: Map<String, ByteArray>) : ProjectDirectory {
        private val names = HashMap<String, LinkedHashSet<String>>().also { all ->
            for (path in files.keys) {
                val steps = path.split('/')
                for (i in steps.indices) {
                    all.getOrPut(steps.take(i).joinToString("/")) { LinkedHashSet() } += if (i < steps.lastIndex) "${steps[i]}/" else steps[i]
                }
            }
        }

        override fun read(path: String): ByteArray? = files[path]

        override fun list(path: String): List<String> = names[path].orEmpty().toList()
    }

    private fun settings(schematic: Schematic?): Json.Object {
        val meta = Json.Object(mapOf("filename" to Json.Text("$name.kicad_pro"), "version" to Json.of(SETTINGS_VERSION)))
        var settings = (board?.let(project::boardSettings) ?: project.head.settings).with("meta", meta)
        if (project.head.accepted.isNotEmpty()) settings = settings.withSchematicExclusions(project.head.accepted)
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
        val OWN = listOf(FOOTPRINTS, SYMBOLS, CACHE)
    }
}
