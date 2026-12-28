package dittotrace.project

import dittotrace.board.format.BoardShelves
import dittotrace.board.format.FootprintShelf
import dittotrace.board.format.OpenedFile
import dittotrace.board.format.readBoardFiles
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.PartFileError
import dittotrace.files.Json
import dittotrace.model.Bytes
import dittotrace.model.Uuid
import dittotrace.schematic.Schematic
import dittotrace.schematic.TopSheet
import dittotrace.schematic.files.schematicProject
import dittotrace.schematic.format.OpenedSheets
import dittotrace.schematic.format.SheetShelves
import dittotrace.schematic.format.SymbolShelf
import dittotrace.schematic.format.readSheetFiles
import dittotrace.schematic.format.sheetId
import dittotrace.schematic.format.sheetsShownBy
import dittotrace.schematic.rememberingReferences
import dittotrace.settings.format.frozenSettings
import dittotrace.settings.format.toFreeze
import dittotrace.yaml.YamlError
import dittotrace.yaml.YamlWriter

/** Gives what [read] makes of the file at [path], or stops with a [ProjectError] that names the file and the line. */
internal inline fun <T> inFile(path: String, read: () -> T): T = try {
    read()
} catch (error: YamlError) {
    throw ProjectError("${error.file ?: path}, line ${error.line}: ${error.reason}", error)
}

private inline fun <T> partFiles(folder: String, ending: String, read: () -> T): T = try {
    read()
} catch (error: PartFileError) {
    throw ProjectError("$folder${error.name}$ending: ${error.reason}", error)
}

internal const val FOOTPRINT_ENDING = ".kicad_mod"
internal const val SYMBOL_ENDING = ".kicad_sym"

/** The files in the [folder] that end in [ending], by what is left of their names. */
private fun Map<String, ByteArray>.shelf(folder: String, ending: String = ""): Map<String, ByteArray> =
    keys.filter { it.startsWith(folder) && it.endsWith(ending) }
        .associate { it.removePrefix(folder).removeSuffix(ending) to getValue(it) }

internal fun fileShelf(files: Map<String, ByteArray>) = FileShelf(files.shelf(FILES).mapValues { Bytes(it.value) })

/** What of the shared [settings] the copper of a board follows from, as one text. */
internal fun sharedText(settings: Json.Object): ByteArray =
    YamlWriter(0).also { it.frozenSettings("shared", settings.toFreeze()) }.toByteArray()

/** What does not have to be read, as it is known. */
private fun <T> known(value: T): Lazy<T> = lazyOf(value)

private fun <T> onceNeeded(read: () -> T): Lazy<T> = lazy(LazyThreadSafetyMode.PUBLICATION, read)

/**
 * What the files of a project say, each read when it is first asked for. The projects that edits give share what is the same in them.
 * [savedPinIds] are the ids that pins get in files, by those that the schematic has them under.
 */
internal class ReadFiles(
    val shelf: Lazy<FileShelf>,
    val footprints: Lazy<FootprintShelf>,
    val symbols: Lazy<SymbolShelf>,
    val boards: Map<String, Lazy<OpenedFile>>,
    val schematic: Lazy<OpenedSheets?>,
    val savedPinIds: Map<Uuid, Uuid> = emptyMap(),
) {
    fun with(shelves: BoardShelves, written: Map<String, OpenedFile>) = ReadFiles(
        known(shelves.files),
        known(shelves.footprints),
        symbols,
        boards + written.mapValues {
            known(it.value)
        },
        schematic,
        savedPinIds,
    )

    fun with(opened: OpenedSheets, savedPinIds: Map<Uuid, Uuid>) =
        ReadFiles(known(opened.shelves.files), footprints, known(opened.shelves.symbols), boards, known(opened), savedPinIds)

    /** This where the settings of [head] are others, which the schematic was read with. */
    fun withSchematicOf(head: ProjectHead, files: Map<String, ByteArray>) =
        ReadFiles(shelf, footprints, symbols, boards, onceNeeded { readSchematic(head, files, shelf, symbols) }, savedPinIds)

    /** This where all boards are to be read again. */
    fun withBoardsOf(head: ProjectHead, files: Map<String, ByteArray>) =
        ReadFiles(shelf, footprints, symbols, boardsOf(head, files, footprints, shelf), schematic, savedPinIds)

    companion object {
        /** The files of the project with this [head], where no more than the project's own file was read. */
        fun of(head: ProjectHead, files: Map<String, ByteArray>, savedPinIds: Map<Uuid, Uuid> = emptyMap()): ReadFiles {
            val shelf = onceNeeded { fileShelf(files) }
            val footprints = onceNeeded {
                partFiles(FOOTPRINTS, FOOTPRINT_ENDING) { FootprintShelf.of(files.shelf(FOOTPRINTS, FOOTPRINT_ENDING)) }
            }
            val symbols = onceNeeded { partFiles(SYMBOLS, SYMBOL_ENDING) { SymbolShelf.of(files.shelf(SYMBOLS, SYMBOL_ENDING)) } }
            val boards = boardsOf(head, files, footprints, shelf)
            return ReadFiles(shelf, footprints, symbols, boards, onceNeeded { readSchematic(head, files, shelf, symbols) }, savedPinIds)
        }

        private fun boardsOf(
            head: ProjectHead,
            files: Map<String, ByteArray>,
            footprints: Lazy<FootprintShelf>,
            shelf: Lazy<FileShelf>,
        ): Map<String, Lazy<OpenedFile>> {
            val shared = onceNeeded { sharedText(head.settings) }
            val sheets = onceNeeded { sheetNames(head, files) }
            return head.boards.associate { board ->
                board.file to onceNeeded {
                    val bytes = files[board.file] ?: refuse("The file ${board.file} of the board ${board.name} is not there")
                    val shelves = BoardShelves(footprints.value, shelf.value, sheets.value)
                    val copper = files[if (board.isLocked) board.fillFile else board.cacheFile]
                    inFile(board.file) { readBoardFiles(bytes, board.file, shelves, copper, shared.value) }
                }
            }
        }
    }
}

/** The files of the sheets that the schematic shows, by path. Those that are not there are left out, and those that a broken one shows. */
internal fun sheetFiles(head: ProjectHead, find: (path: String) -> ByteArray?): Map<String, ByteArray> {
    val found = LinkedHashMap<String, ByteArray>()
    val waiting = ArrayDeque(head.sheets.map { it.file })
    while (waiting.isNotEmpty()) {
        val path = waiting.removeFirst()
        if (path in found || !isSafePath(path)) continue
        val bytes = find(path) ?: continue
        found[path] = bytes
        waiting += try {
            sheetsShownBy(bytes).map { it.file }
        } catch (_: YamlError) {
            emptyList()
        }
    }
    return found
}

private fun readSchematic(
    head: ProjectHead,
    files: Map<String, ByteArray>,
    shelf: Lazy<FileShelf>,
    symbols: Lazy<SymbolShelf>,
): OpenedSheets? {
    val sheets = sheetFiles(head, files::get)
    if (head.sheets.none { it.file in sheets }) return null
    val settings = schematicProject("", head.settings).settings.copy(project = head.name, folder = "")
    val ids = sheets.mapValues { (path, bytes) -> inFile(path) { sheetId(bytes) } }
    val tops = head.sheets.mapNotNull { sheet ->
        (sheet.id ?: ids[sheet.file])?.let { TopSheet(it, sheet.file, sheet.name, sheet.page) }
    }
    val shelves = SheetShelves(symbols.value, shelf.value)
    val opened = inFile(SCHEMATIC) { readSheetFiles(sheets, tops, settings, shelves) }
    val whole = opened.schematic.withEmbedded(head.embedded).withNetChains(head.netChains)
    return OpenedSheets(whole.rememberingReferences(), opened.shelves)
}
