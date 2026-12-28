package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.format.BoardContents
import dittotrace.board.format.BoardFiles
import dittotrace.board.format.BoardShelves
import dittotrace.board.format.FootprintShelf
import dittotrace.board.format.OpenedFile
import dittotrace.board.format.writeBoardFiles
import dittotrace.board.project.OpenedBoard
import dittotrace.board.project.openBoard
import dittotrace.expressions.Surroundings
import dittotrace.files.LibraryTable
import dittotrace.model.Uuid
import dittotrace.packing.PackingError
import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.withSchematicSettings
import dittotrace.schematic.format.OpenedSheets
import dittotrace.schematic.format.SheetShelves
import dittotrace.schematic.format.savedPinIds
import dittotrace.schematic.format.writeSheetFile
import dittotrace.settings.format.sharedByBoards

/** What keeps the cache out of Git without a change to what the user tells Git. */
internal const val IGNORE_FILE = "$CACHE.gitignore"
private val IGNORE_ALL = "*\n".encodeToByteArray()

/**
 * A project with all of its files: one schematic, and the boards that are laid out for it. It is saved as a directory, which suits Git,
 * or as one file that holds the same files, byte by byte. [head] is what the project's own file says, and [files] are all others, by
 * their paths from the directory of the project. A project never changes: edits give another one.
 */
class Project internal constructor(val head: ProjectHead, val files: Map<String, ByteArray>, internal val read: ReadFiles) {
    internal constructor(head: ProjectHead, files: Map<String, ByteArray>) : this(head, files, ReadFiles.of(head, files))

    private val headFile by lazy(LazyThreadSafetyMode.PUBLICATION) {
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
    fun toFile(): ByteArray =
        Zip.write(listOf(ZipEntry(ProjectHead.FILE, headFile)) + files.keys.sorted().map { ZipEntry(it, files.getValue(it)) })

    /** This with what nothing in [files] depends on changed in [head]. */
    internal fun with(head: ProjectHead): Project = Project(head, files, read)

    /** This with [files], of which any may be other ones than before. */
    internal fun readAnew(head: ProjectHead, files: Map<String, ByteArray>): Project = Project(head, files)

    /** This with [content] as the file at [path], or without that where the content is null. */
    fun withFile(path: String, content: ByteArray?): Project {
        if (path == ProjectHead.FILE) refuse("$path is the project's own file")
        val changed = if (content == null) files - path else files + (checkedPath(path) to content)
        checkApart(changed.keys)
        return readAnew(head, changed)
    }

    /** Reads the schematic; null where the project has none or its first sheet is not there. */
    fun loadSchematic(): Schematic? = read.schematic.value?.schematic

    /** This with [schematic] saved in it, and without the sheets that are not shown any more. */
    fun withSchematic(schematic: Schematic): Project {
        val opened = if (read.schematic.isInitialized()) read.schematic.value else null
        val shelves = SheetShelves(opened?.shelves?.symbols ?: read.symbols.value, read.shelf.value).updated(schematic)
        val pinIds = savedPinIds(schematic)
        val named = head.accepted.flatMapTo(HashSet<Uuid>()) { it.items }
        val changed = HashMap(files)
        changed -= sheetFiles(head, files::get).keys
        for (path in schematic.files.keys) changed[checkedPath(path)] = writeSheetFile(schematic, path, shelves, named)
        changed.replaceIn(SYMBOLS, SYMBOL_ENDING, shelves.symbols.toByteArrays())
        changed.replaceIn(FILES, "", shelves.files.toByteArrays())
        checkApart(changed.keys)
        val settings = head.settings.withSchematicSettings("", schematic.settings.copy(project = "", folder = "")).sharedByBoards()
        val sheets = schematic.tops.map {
            ProjectSheet(it.file, it.name, it.page, it.id.takeIf { id -> id != schematic.files[it.file]?.id })
        }
        val saved = head.copy(sheets = sheets, embedded = schematic.embedded, netChains = schematic.netChains)
        return Project(saved, sameBytes(changed), read.with(OpenedSheets(schematic, shelves), pinIds)).withShared(settings)
    }

    /** These with those of the [folder] that end in [ending] made to be [new], by their names without either. */
    private fun MutableMap<String, ByteArray>.replaceIn(folder: String, ending: String, new: Map<String, ByteArray>) {
        keys.removeAll { it.startsWith(folder) && it.endsWith(ending) }
        for ((name, bytes) in new) this[folder + name + ending] = bytes
    }

    /** The [changed] files, where those that say the same as before are the same. */
    private fun sameBytes(changed: Map<String, ByteArray>): Map<String, ByteArray> =
        changed.mapValues { (path, bytes) -> files[path]?.takeIf { it === bytes || it.contentEquals(bytes) } ?: bytes }

    /** All that the file of [board] says. */
    internal fun opened(board: ProjectBoard): OpenedFile =
        (read.boards[board.file] ?: refuse("The project has no board ${board.name}")).value

    fun readBoard(board: ProjectBoard): Board = opened(board).board

    /**
     * Whether the copper of [board] is there: the fills of its areas, and teardrops. Where it is not, it has to be filled anew, as
     * after a clone with Git, which does not take it along.
     */
    fun hasCopper(board: ProjectBoard): Boolean = opened(board).hasCopper

    /** Opens a board under its own rules, as what [variant] of the design it is laid out for or else is to be shown. */
    fun openBoard(board: ProjectBoard, world: Surroundings, variant: String = board.scope.variant): OpenedBoard {
        val contents = opened(board).contents
        return openBoard(contents.board, "${nameOf(board.file)}.kicad_pcb", boardSettings(board), contents.settings.rules, world, variant)
    }

    /**
     * This with each of [boards] saved. That their areas are not [filled] as they are now has to be said, so that no copper is kept
     * that does not fit the rest. Boards that are saved together keep one file for what they have in common of the parts.
     */
    fun withBoards(boards: Map<ProjectBoard, Board>, filled: Boolean = true): Project {
        for (board in boards.keys) if (head.board(board.file)?.isLocked == true) refuse("The board ${board.name} is locked")
        return withContents(boards.map { (board, content) -> board to opened(board).contents.with(content) }.toMap()) { filled }
    }

    /** This with [content] saved as the layout of [board]. */
    fun withBoard(board: ProjectBoard, content: Board, filled: Boolean = true): Project = withBoards(mapOf(board to content), filled)

    /** This with other [contents] of boards, which are among those of [head], and with the copper of those where [hasCopper]. */
    internal fun withContents(
        contents: Map<ProjectBoard, BoardContents>,
        head: ProjectHead = this.head,
        hasCopper: (ProjectBoard) -> Boolean,
    ): Project {
        val known = contents.keys.mapNotNull { read.boards[it.file] }.filter { it.isInitialized() }.map { it.value.shelves.footprints }
        val shelves = BoardShelves(read.footprints.value.knowing(known), read.shelf.value)
            .updated(contents.entries.associate { it.key.file to it.value.board }, footprintsOfOthers(contents.keys))
        val shared = sharedText(head.settings)
        val changed = HashMap(files)
        for ((board, content) in contents) {
            val written = writeBoardFiles(content, board.file, shelves, shared)
            changed.put(board, if (hasCopper(board)) written else BoardFiles(written.board, NONE))
        }
        changed.replaceIn(FOOTPRINTS, FOOTPRINT_ENDING, shelves.footprints.toByteArrays())
        changed.replaceIn(FILES, "", shelves.files.toByteArrays())
        checkApart(changed.keys)
        val opened = contents.entries.associate { (board, content) ->
            board.file to OpenedFile(content, shelves, hasCopper(board), emptyList())
        }
        return Project(head, sameBytes(changed), read.with(shelves, opened))
    }

    private fun MutableMap<String, ByteArray>.put(board: ProjectBoard, written: BoardFiles) {
        this[board.file] = written.board
        this -= listOf(board.fillFile, board.cacheFile)
        if (written.copper.isEmpty()) return
        if (board.isLocked) {
            this[board.fillFile] = written.copper
        } else {
            this[board.cacheFile] = written.copper
            this[IGNORE_FILE] = IGNORE_ALL
        }
    }

    /** The footprint files that all boards but [saved] need. Where one can't be read, any file could be its own. */
    private fun footprintsOfOthers(saved: Set<ProjectBoard>): Set<String> {
        val own = saved.mapTo(HashSet()) { it.file }
        val names = HashSet<String>()
        for (board in head.boards) {
            val bytes = if (board.file in own) continue else files[board.file] ?: continue
            names += try {
                inFile(board.file) { FootprintShelf.namesIn(bytes) }
            } catch (_: ProjectError) {
                read.footprints.value.toByteArrays().keys
            }
        }
        return names
    }

    companion object {
        private val NONE = ByteArray(0)

        /** Whether [file] is one with a whole project in it. */
        fun isProject(file: ByteArray): Boolean = Zip.isZip(file)

        /** A project with no boards and no schematic yet. */
        fun empty(name: String): Project = Project(ProjectHead(name), emptyMap())

        /** Opens the project that is in one [file], or stops with a [ProjectError]. */
        fun read(file: ByteArray): Project {
            val entries = try {
                Zip.read(file)
            } catch (error: PackingError) {
                throw ProjectError("The file is damaged: ${error.message}", error)
            }
            entries.forEach { checkedPath(it.name) }
            checkApart(entries.map { it.name })
            val all = entries.associate { it.name to it.bytes }
            val own = all[ProjectHead.FILE] ?: refuse("There is no project in the file")
            val files = all - ProjectHead.FILE
            return Project(inFile(ProjectHead.FILE) { readHead(own, fileShelf(files)) }, files)
        }
    }
}

private fun BoardContents.with(board: Board) = BoardContents(board, settings, accepted, frozen)

fun Project.renamed(name: String): Project {
    if (name.isBlank()) refuse("The project has no name")
    return readAnew(head.copy(name = name), files)
}

/** This with other libraries that it adds to those of the user, one table for each kind. */
fun Project.withLibraries(libraries: List<LibraryTable>): Project = with(head.copy(libraries = libraries))
