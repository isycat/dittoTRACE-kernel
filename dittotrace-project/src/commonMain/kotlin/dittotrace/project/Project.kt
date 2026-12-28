package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.format.OpenedFile
import dittotrace.board.project.OpenedBoard
import dittotrace.board.project.openBoard
import dittotrace.drawing.FontSource
import dittotrace.expressions.Surroundings
import dittotrace.files.LibraryTable
import dittotrace.packing.PackingError
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry
import dittotrace.schematic.Schematic
import dittotrace.schematic.format.savedPinIds

/** What keeps the cache out of Git without a change to what the user tells Git. */
internal const val IGNORE_FILE = "$CACHE.gitignore"

/**
 * A project with all of its files: one schematic, and the boards that are laid out for it. It is saved as a directory, which suits Git,
 * or as one file that holds the same files, byte by byte. [head] is what the project's own file says, and [files] are all others, by
 * their paths from the directory of the project. A project never changes: edits give another one.
 */
class Project internal constructor(val head: ProjectHead, val files: ProjectFiles, internal val read: ReadFiles) {
    internal constructor(head: ProjectHead, files: ProjectFiles) : this(head, files, ReadFiles.of(head, files))

    internal val headFile by lazy(LazyThreadSafetyMode.PUBLICATION) {
        head.copy(attached = attached()).toFile(read.shelf.value, read.savedPinIds)
    }

    /** The files that are in none of the folders of a project, where opening it looks by itself. */
    private fun attached(): List<String> {
        val libraries = head.libraries.flatMap { it.rows }.map { it.uri.removePrefix(IN_PROJECT) }
        val known = sheetFiles(head, files::get).keys + head.boards.flatMap { listOf(it.file, it.fillFile) } + libraries
        val folders = listOf(SCHEMATIC, BOARDS, PARTS, FILES, LIBRARIES, CACHE) + libraries.map { "$it/" }
        return files.keys.filter { path -> path !in known && folders.none(path::startsWith) }.sorted()
    }

    /** All that a directory with the project in it holds, by path. */
    fun toDirectory(): Map<String, ByteArray> = mapOf(ProjectHead.FILE to headFile) + files

    /** The one file that holds the project. The same project always comes to the same bytes. */
    fun toFile(): ByteArray = Zip.write(listOf(ZipEntry(ProjectHead.FILE, headFile, ZipEntry.Packing.QUICK)) + files.packed())

    /** This with what nothing in [files] depends on changed in [head]. */
    internal fun with(head: ProjectHead): Project = Project(head, files, read)

    /** This with [files], of which any may be other ones than before. */
    internal fun readAnew(head: ProjectHead, files: ProjectFiles): Project = Project(head, files)

    /** This with [content] as the file at [path], or without that where the content is null. */
    fun withFile(path: String, content: ByteArray?): Project {
        if (path == ProjectHead.FILE) refuse("$path is the project's own file")
        val changed = if (content == null) files - path else files + (checkedPath(path) to content)
        checkApart(changed.keys)
        return readAnew(head, changed)
    }

    /** Reads the schematic; null where the project has none or its first sheet is not there. */
    fun loadSchematic(): Schematic? = read.schematic.value?.schematic

    /** All that the file of [board] says. */
    internal fun opened(board: ProjectBoard): OpenedFile =
        (read.boards[board.file] ?: refuse("The project has no board ${board.name}")).value

    fun readBoard(board: ProjectBoard): Board = opened(board).board

    /**
     * Whether the copper of [board] is there: the fills of its areas, and teardrops. Where it is not, it has to be filled anew, as
     * after a clone with Git, which does not take it along.
     */
    fun hasCopper(board: ProjectBoard): Boolean = opened(board).hasCopper

    /**
     * Opens a board under its own rules, as what [variant] of the design it is laid out for or else is to be shown. Fonts that the board
     * does not carry with it come from [fonts].
     */
    fun openBoard(
        board: ProjectBoard,
        world: Surroundings,
        variant: String = board.scope.variant,
        fonts: FontSource = FontSource.NONE,
    ): OpenedBoard {
        val contents = opened(board).contents
        val file = "${nameOf(board.file)}.kicad_pcb"
        return openBoard(contents.board, file, boardSettings(board), contents.settings.rules, world, variant, fonts)
    }

    companion object {
        /** Whether [file] is one with a whole project in it. */
        fun isProject(file: ByteArray): Boolean = Zip.isZip(file)

        /** A project with no boards and no schematic yet. */
        fun empty(name: String): Project = Project(ProjectHead(name), ProjectFiles(emptyMap()))

        /** Opens the project that is in one [file], or stops with a [ProjectError]. */
        fun read(file: ByteArray): Project {
            val entries = try {
                Zip.open(file)
            } catch (error: PackingError) {
                throw ProjectError("The file is damaged: ${error.message}", error)
            }
            entries.forEach { checkedPath(it.name) }
            checkApart(entries.map { it.name })
            val all = ProjectFiles(entries.associateBy { it.name })
            val own = all[ProjectHead.FILE] ?: refuse("There is no project in the file")
            val files = all - ProjectHead.FILE
            return Project(inFile(ProjectHead.FILE) { readHead(own, fileShelf(files)) }, files)
        }
    }
}

fun Project.renamed(name: String): Project {
    if (name.isBlank()) refuse("The project has no name")
    return readAnew(head.copy(name = name), files)
}

/** This with other libraries that it adds to those of the user, one table for each kind. */
fun Project.withLibraries(libraries: List<LibraryTable>): Project = with(head.copy(libraries = libraries))

/** What a person should know of the file of [board], such as what a merge with Git has left odd in it. */
fun Project.warnings(board: ProjectBoard): List<String> = opened(board).warnings
