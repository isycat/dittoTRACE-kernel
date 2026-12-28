package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.format.BoardContents
import dittotrace.board.format.BoardFiles
import dittotrace.board.format.BoardShelves
import dittotrace.board.format.FootprintShelf
import dittotrace.board.format.OpenedFile
import dittotrace.board.format.writeBoardFiles
import dittotrace.model.Uuid
import dittotrace.schematic.Schematic
import dittotrace.schematic.files.withSchematicSettings
import dittotrace.schematic.format.OpenedSheets
import dittotrace.schematic.format.SheetShelves
import dittotrace.schematic.format.savedPinIds
import dittotrace.schematic.format.writeSheetFile
import dittotrace.settings.format.sharedByBoards

private val IGNORE_ALL = "*\n".encodeToByteArray()
private val NONE = ByteArray(0)

/** This with [schematic] saved in it, and without the sheets that are not shown any more. */
fun Project.withSchematic(schematic: Schematic): Project {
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
private fun Project.sameBytes(changed: Map<String, ByteArray>): Map<String, ByteArray> =
    changed.mapValues { (path, bytes) -> files[path]?.takeIf { it === bytes || it.contentEquals(bytes) } ?: bytes }

/**
 * This with each of [boards] saved. That their areas are not [filled] as they are now has to be said, so that no copper is kept
 * that does not fit the rest. Boards that are saved together keep one file for what they have in common of the parts.
 */
fun Project.withBoards(boards: Map<ProjectBoard, Board>, filled: Boolean = true): Project {
    for (board in boards.keys) if (head.board(board.file)?.isLocked == true) refuse("The board ${board.name} is locked")
    return withContents(boards.map { (board, content) -> board to opened(board).contents.with(content) }.toMap()) { filled }
}

/** This with [content] saved as the layout of [board]. */
fun Project.withBoard(board: ProjectBoard, content: Board, filled: Boolean = true): Project = withBoards(mapOf(board to content), filled)

/** This with other [contents] of boards, which are among those of [head], and with the copper of those where [hasCopper]. */
internal fun Project.withContents(
    contents: Map<ProjectBoard, BoardContents>,
    head: ProjectHead = this.head,
    hasCopper: (ProjectBoard) -> Boolean,
): Project {
    val known = contents.keys.mapNotNull { read.boards[it.file] }.filter { it.isInitialized() }.map { it.value.shelves.footprints }
    val schematic = if (read.schematic.isInitialized()) read.schematic.value?.schematic else null
    val sheets = schematic?.sheetNames() ?: sheetNames(head, files)
    val shelves = BoardShelves(read.footprints.value.knowing(known), read.shelf.value, sheets)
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
private fun Project.footprintsOfOthers(saved: Set<ProjectBoard>): Set<String> {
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

private fun BoardContents.with(board: Board) = BoardContents(board, settings, accepted, frozen)
