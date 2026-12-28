package dittotrace.project

import dittotrace.board.sync.BoardScope
import dittotrace.drawing.Color
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.FileHead
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.carriedFiles
import dittotrace.files.LibraryTable
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.schematic.NetChain
import dittotrace.schematic.PinType
import dittotrace.schematic.checks.Check
import dittotrace.schematic.checks.Exclusion
import dittotrace.schematic.checks.PinRules
import dittotrace.settings.format.CheckNames
import dittotrace.settings.format.ProjectSettingsFormat
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.id

/** Schematics count in ten thousandths of a millimetre. */
private const val PLACES = 4
private const val KIND = "project"
private const val SHEETS = "schematic"
private const val BOARD_LIST = "boards"
private const val CHAINS = "chains"
private const val LIBRARY_LIST = "libraries"
private const val ATTACHED = "attached"
private const val CARRIES_FONTS = "carries fonts"
private const val CARRIED_FILES = "files"

private val SEVERITIES = listOf(Severity.IGNORED, Severity.WARNING, Severity.ERROR)

private fun word(severity: Severity) = when (severity) {
    Severity.IGNORED -> "ignore"
    Severity.WARNING -> "warning"
    else -> "error"
}

private val SETTINGS = ProjectSettingsFormat(
    CheckNames(Check.entries.groupBy { it.key }.mapValues { word(it.value.last().usual) }),
    PinType.entries.map { it.name.lowercase().replace('_', ' ') },
    PinType.entries.map { a -> PinType.entries.map { b -> SEVERITIES.indexOf(PinRules.USUAL[a, b]) } },
)

/**
 * The project's own file, for one whose carried files are on the [shelf]. [savedIds] are the ids that pins have once the sheets are
 * opened again.
 */
internal fun ProjectHead.toFile(shelf: FileShelf, savedIds: Map<Uuid, Uuid> = emptyMap()): ByteArray {
    val yaml = YamlWriter(PLACES)
    FileHead.write(yaml, KIND)
    yaml.text("name", name)
    yaml.sheets(sheets)
    yaml.list(BOARD_LIST, boards) { item { board(it) } }
    SETTINGS.write(yaml, settings)
    yaml.section(LIBRARY_LIST) {
        for (kind in LibraryTable.Kind.entries) {
            list(kind.word, libraries.filter { it.kind == kind }.flatMap { it.rows }) { item { library(it) } }
        }
    }
    yaml.list(CHAINS, netChains.sortedBy { it.name }) { item { chain(it, savedIds) } }
    yaml.carriedFiles(embedded, shelf)
    yaml.list(ATTACHED, attached) { textItem(it) }
    yaml.accepted(accepted.map { fault -> fault.copy(items = fault.items.map { savedIds[it] ?: it }) })
    return yaml.toByteArray()
}

/** Reads the project's own file, for one with these files on the [shelf]. */
internal fun readHead(file: ByteArray, shelf: FileShelf): ProjectHead {
    val settings = SETTINGS.reader()
    var head = ProjectHead("")
    val root = YamlNode.of(file, PLACES)
    root.entries { key, node ->
        head = when (key) {
            "name" -> head.copy(name = node.text())
            SHEETS -> head.copy(sheets = node.sheets())
            BOARD_LIST -> head.copy(boards = node.list { it.board() })
            LIBRARY_LIST -> head.copy(libraries = node.libraries())
            CHAINS -> head.copy(netChains = node.list { it.chain() })
            CARRIES_FONTS -> head.copy(embedded = head.embedded.copy(hasFonts = node.flag()))
            CARRIED_FILES -> head.copy(embedded = EmbeddedFiles(node.carriedFiles(shelf), head.embedded.hasFonts))
            ATTACHED -> head.copy(attached = node.list { it.path() })
            ACCEPTED -> head.copy(accepted = node.accepted())
            else -> if (FileHead.read(key, node, KIND) || settings.read(key, node)) head else node.unknown(key)
        }
    }
    if (head.name.isEmpty()) root.fail("The project has no name")
    return head.copy(settings = settings.settings())
}

private fun YamlNode.path(): String = text().also { if (!isSafePath(it)) fail("'$it' is not the path of a file in the project") }

private fun YamlWriter.sheets(sheets: List<ProjectSheet>) {
    val single = sheets.singleOrNull()
    if (single != null && single == ProjectSheet(single.file)) return text(SHEETS, single.file)
    list(SHEETS, sheets) { sheet ->
        item {
            text("file", sheet.file)
            if (sheet.name != ROOT) text("name", sheet.name)
            if (sheet.page != "1") text("page", sheet.page)
            sheet.id?.let { line("id") { id(it) } }
        }
    }
}

private fun YamlNode.sheets(): List<ProjectSheet> = if (!isList) {
    listOf(ProjectSheet(path()))
} else {
    list { node ->
        val entries = Entries(node)
        val file = entries.need("file").path()
        val sheet =
            ProjectSheet(file, entries.take("name")?.text() ?: ROOT, entries.take("page")?.text() ?: "1", entries.take("id")?.line()?.id())
        sheet.also { entries.finish() }
    }
}

private fun YamlWriter.board(board: ProjectBoard) {
    text("name", board.name)
    text("file", board.file)
    if (board.scope.variant.isNotEmpty()) text("variant", board.scope.variant)
    list("leaves out", board.scope.leftOut.sorted()) { textItem(it.toString()) }
    if (board.isLocked) flag("locked", true)
}

private fun YamlNode.board(): ProjectBoard {
    val entries = Entries(this)
    val file = entries.need("file").path()
    val leftOut = entries.take("leaves out")?.list { it.idPath() }.orEmpty()
    val scope = BoardScope(entries.text("variant"), leftOut.toSet())
    return ProjectBoard(file, entries.need("name").text(), scope, entries.flag("locked")).also { entries.finish() }
}

private val LibraryTable.Kind.word: String
    get() = when (this) {
        LibraryTable.Kind.SYMBOLS -> "symbols"
        LibraryTable.Kind.FOOTPRINTS -> "footprints"
        LibraryTable.Kind.DESIGN_BLOCKS -> "design blocks"
    }

private const val USUAL_LIBRARY = "KiCad"

/** What a library table has before a path that starts at the project. */
internal const val IN_PROJECT: String = "\${KIPRJMOD}/"

private fun YamlWriter.library(row: LibraryTable.Row) {
    text("name", row.name)
    text("at", if (row.uri.startsWith(IN_PROJECT)) row.uri.removePrefix(IN_PROJECT) else row.uri)
    if (row.type != USUAL_LIBRARY) text("type", row.type)
    if (row.options.isNotEmpty()) text("options", row.options)
    if (row.description.isNotEmpty()) text("description", row.description)
    if (row.isDisabled) flag("off", true)
    if (row.isHidden) flag("hidden", true)
}

/** Whether a library [at] this place is one of the project, and not one that a variable or a whole path or address leads to. */
private fun isOfProject(at: String) = !at.startsWith('$') && !at.startsWith('/') && ':' !in at

private fun YamlNode.library(): LibraryTable.Row {
    val entries = Entries(this)
    val at = entries.need("at").text()
    return LibraryTable.Row(
        entries.need("name").text(),
        if (isOfProject(at)) IN_PROJECT + at else at,
        entries.take("type")?.text() ?: USUAL_LIBRARY,
        entries.text("options"),
        entries.text("description"),
        entries.flag("off"),
        entries.flag("hidden"),
    ).also { entries.finish() }
}

private fun YamlNode.libraries(): List<LibraryTable> {
    val rows = map { node -> node.list { it.library() } to node }
    val kinds = LibraryTable.Kind.entries.associateBy { it.word }
    return rows.map { (word, found) -> LibraryTable(kinds[word] ?: found.second.unknown(word), found.first) }
}

private fun Color.text(): String = toHex().let { if (Color.parse(it) == this) it.lowercase() else toCss() }

private fun YamlWriter.chain(chain: NetChain, savedIds: Map<Uuid, Uuid>) {
    fun end(key: String, end: NetChain.End?) = section(key) {
        if (end == null) return@section
        text("symbol", end.reference)
        text("pin", end.number)
        end.pin?.let { pin -> line("id") { id(savedIds[pin] ?: pin) } }
        end.path?.let { text("sheet", it.toString()) }
    }
    text("name", chain.name)
    end("from", chain.from)
    end("to", chain.to)
    if (chain.netClass.isNotEmpty()) text("net class", chain.netClass)
    if (chain.color != Color.UNSPECIFIED) text("color", chain.color.text())
    texts("nets", chain.nets.sorted())
}

private fun YamlNode.chainEnd(): NetChain.End {
    val entries = Entries(this)
    return NetChain.End(
        entries.text("symbol"),
        entries.text("pin"),
        entries.take("id")?.line()?.id(),
        entries.take("sheet")?.let { it.idPath() },
    ).also { entries.finish() }
}

private fun YamlNode.chain(): NetChain {
    val entries = Entries(this)
    return NetChain(
        entries.need("name").text(),
        entries.take("from")?.chainEnd(),
        entries.take("to")?.chainEnd(),
        entries.text("net class"),
        entries.take("color")?.let { Color.parse(it.text()) ?: it.fail("A colour is written as '#c84db0'") } ?: Color.UNSPECIFIED,
        entries.take("nets")?.texts().orEmpty().toSet(),
    ).also { entries.finish() }
}
