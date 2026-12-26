package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.project.OpenedBoard
import dittotrace.board.project.openBoard
import dittotrace.expressions.Surroundings
import dittotrace.files.format
import dittotrace.packing.PackingError
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.LoadedSchematic
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.files.saveSchematic
import dittotrace.schematic.files.withSchematicSettings

/**
 * A project with all of its files: one schematic, and the boards that are laid out for it. It is saved as a directory, which suits Git,
 * or as one file that holds the same files, byte by byte. The [files] are those of KiCad and what they name, by their paths from the
 * directory of the project; [head] is what the project's own file, [headFile], says. A project never changes: edits give another one.
 */
class Project(val head: ProjectHead, val files: Map<String, ByteArray>, val headFile: String = ProjectHead.FILE) {
    /** All that a directory with the project in it holds, by path. */
    fun toDirectory(): Map<String, ByteArray> = mapOf(headFile to head.toFile()) + files

    /** The one file that holds the project. The same project always comes to the same bytes. */
    fun toFile(): ByteArray {
        val all = listOf(ZipEntry(headFile, head.toFile())) + files.keys.sorted().map { ZipEntry(it, files.getValue(it)) }
        return Zip.write(all)
    }

    /** Of the files that a directory has from the project [before], those that are no longer in this one, to be deleted when it is saved there. */
    fun noLongerIn(before: Project): Set<String> = before.toDirectory().keys - files.keys - headFile

    internal fun with(head: ProjectHead = this.head, files: Map<String, ByteArray> = this.files) = Project(head, files, headFile)

    /** This with [content] as the file at [path], or without that where the content is null. */
    fun withFile(path: String, content: ByteArray?): Project =
        with(files = if (content == null) files - path else files + (checkedPath(path) to content))

    /** Reads the schematic; null where the project has none or its first sheet is not there. */
    fun loadSchematic(): LoadedSchematic? = head.schematic?.let { loadSchematicProject(it, head.settings, files::get) }

    /** This with [schematic] saved in it, and without the sheets that were shown [before] and are not any more. */
    fun withSchematic(schematic: Schematic, before: Schematic? = null): Project {
        val gone = before?.files?.keys.orEmpty() - schematic.files.keys
        val saved = with(
            if (head.schematic in schematic.files) head else head.copy(schematic = schematic.tops.firstOrNull()?.file),
            files - gone + saveSchematic(schematic),
        )
        val settings = saved.settings()
        val changed = settings.withSchematicSettings(head.settings, schematic.settings)
        return if (changed == settings) saved else saved.withSettings(changed)
    }

    fun readBoard(board: ProjectBoard): Board? = files[board.file]?.let { readBoard(it).value }

    /** Opens a board under its own rules, as what [variant] of the design it is laid out for or else is to be shown. */
    fun openBoard(board: ProjectBoard, world: Surroundings, variant: String = board.scope.variant): OpenedBoard? = readBoard(board)?.let {
        openBoard(it, board.file, boardSettings(board), files[board.rulesFile]?.decodeToString(), world, variant)
    }

    /** This with [content] saved as the layout of [board]. */
    fun withBoard(board: ProjectBoard, content: Board): Project = withFile(board.file, writeBoard(content))

    companion object {
        /** Whether [file] is one with a whole project in it. */
        fun isProject(file: ByteArray): Boolean = Zip.isZip(file)

        /** A project with no boards and no schematic yet. */
        fun empty(name: String): Project {
            val settings = "${fileNameOf(name)}.kicad_pro"
            return Project(ProjectHead(name, settings, null), mapOf(settings to usualSettings(settings).format().encodeToByteArray()))
        }

        /** Opens the project that is in one [file], or stops with a [ProjectError]. */
        fun read(file: ByteArray): Project {
            val entries = try {
                Zip.read(file)
            } catch (error: PackingError) {
                throw ProjectError("The file is damaged: ${error.message}", error)
            }
            entries.forEach { checkedPath(it.name) }
            val seen = HashSet<String>()
            entries.find { !seen.add(it.name.lowercase()) }?.let { refuse("The file has ${it.name} twice") }
            val heads = entries.filter {
                '/' !in it.name && it.name.endsWith(".${ProjectHead.EXTENSION}")
            }.filter { ProjectHead.isHead(it.bytes) }
            val own = heads.find { it.name == ProjectHead.FILE } ?: heads.singleOrNull() ?: refuse("There is no project in the file")
            return Project(ProjectHead.parse(own.bytes), entries.filter { it !== own }.associate { it.name to it.bytes }, own.name)
        }
    }
}

/** Makes [paths] part of the project though no file of it names them. They are to be among its files, or put there with [Project.withFile]. */
fun Project.withAttached(paths: List<String>): Project = with(head.copy(attached = paths.map(::checkedPath).distinct()))

fun Project.renamed(name: String): Project = with(head.copy(name = name))
