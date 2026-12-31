package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Zone
import dittotrace.board.files.readBoard
import dittotrace.board.format.BoardContents
import dittotrace.board.project.exclusions
import dittotrace.board.rules.EqualLengthRules
import dittotrace.files.Json
import dittotrace.files.LibraryTable
import dittotrace.files.netClasses
import dittotrace.files.toJson
import dittotrace.model.UuidPath
import dittotrace.schematic.FieldKind
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.FileProblem
import dittotrace.schematic.files.checkSettings
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.fixedFirst
import dittotrace.schematic.mapItems
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.ownOfBoard
import dittotrace.settings.format.sharedByBoards
import dittotrace.syntax.SyntaxError

/**
 * Something that did not come along from or to the files of KiCad: [what] it is, and [where], which is the path of a file. The [loss] is for
 * programs that tell of it in words of their own, with the [name] of what is lost if it has one.
 */
data class NotCarried(val where: String, val what: String, val loss: Loss = Loss.OTHER, val name: String = "")

/** The kinds of things that KiCad has no place for. */
enum class Loss {
    /** Nothing is lost, but the board has a project of its own. */
    OWN_PROJECT,
    LOCK,
    SCOPE,
    OWN_NETS,
    BOARD_CHANGES,
    LENGTHS_THROUGH_RESISTORS,
    RULE,

    /** Only the words say what it is. */
    OTHER,
}

/** A project of KiCad that was opened as one of dittoTRACE. */
class ImportedProject(
    val project: Project,

    /** What the files of KiCad say that is not in the project. */
    val notCarried: List<NotCarried>,

    /** Files and directories, these with a `/` at the end, that no file of the project names. They stay behind. */
    val others: List<String>,

    /** Paths out of the directory that files of the project name. What is there can not come along. */
    val outside: List<String>,

    /** Files and libraries of the project that are not there, or have names that not every system can store. */
    val missing: List<String>,
)

/** The projects of KiCad at the top of [directory], by the names of their project files. */
fun kicadProjectsIn(directory: ProjectDirectory): List<String> = directory.list("").filter { it.endsWith(".kicad_pro") }.sorted()

/**
 * Opens the project of KiCad that [file], at the top of [directory], is of: a project file, a schematic or a board. The files of KiCad
 * stay as they are, since the project is to be saved in a directory of its own. Stops with a [ProjectError] where a file can't be read.
 */
fun importKicadProject(directory: ProjectDirectory, file: String): ImportedProject = KicadImport(kicadFiles(directory, file)).run()

private class KicadImport(private val from: KicadFiles) {
    private val notCarried = ArrayList<NotCarried>()

    /** The files that become others, and so are not taken along as they are. */
    private val replaced = hashSetOf(from.settingsFile, from.rulesFile)
    private val settings = from.files[from.settingsFile]
        ?.let { settingsIn(it) ?: refuse("The settings in ${from.settingsFile} can not be read") } ?: Json.Object(emptyMap())

    /** The paths that sheets get, by those that they have. */
    private val paths = HashMap<String, String>()
    private val libraries = LibraryTable.Kind.entries.mapNotNull { kind ->
        val table = from.files[kind.fileName] ?: return@mapNotNull null
        replaced += kind.fileName
        inKicadFile(kind.fileName) { LibraryTable.parse(table) }.takeIf { it.kind == kind }
    }

    fun run(): ImportedProject {
        val board = from.board?.let { path -> inKicadFile(path) { readBoard(from.files.getValue(path)) } }
        for (warning in board?.warnings.orEmpty()) notCarried += NotCarried(from.board.orEmpty(), warning)
        val schematic = schematic(board?.value)
        replaced += listOfNotNull(from.board)
        val head = ProjectHead(
            from.name,
            settings = settings.sharedByBoards(),
            accepted = checkSettings(settings).exclusions,
            libraries = libraries,
        )
        var project = Project(head, ProjectFiles.of(from.files.filterKeys(::isCarried)))
        if (schematic != null) project = project.withSchematic(schematic)
        if (board != null) {
            val rules = from.files[from.rulesFile]?.decodeToString()
            val found = rules?.let { equalLengthsIn(it, board.value) }
            val all = found?.let { settings.with(NETS, it.classes.toJson()) } ?: settings
            val own = BoardSettings(all.ownOfBoard().withoutExclusions(), found?.text ?: rules)
            val contents = BoardContents(board.value.withSheets(), own, exclusions(settings))
            project = project.withNewBoard(from.name, contents, board.value.isFilled())
        }
        return ImportedProject(project, notCarried, from.unused.others, from.unused.outside, from.unused.missing)
    }

    /** What the [rules] of KiCad ask of the lengths in a net class is a setting of that class here. */
    private fun equalLengthsIn(rules: String, board: Board): EqualLengthRules.Found? {
        val classes = netClasses(settings[NETS] as? Json.Object ?: return null)
        return EqualLengthRules(classes, board.nets.table.items.map { it.name }.filter { it.isNotEmpty() }).foundIn(rules)
    }

    private fun isCarried(path: String): Boolean {
        if (path in replaced) return false
        val isTaken = path.startsWith(FOOTPRINTS) || path.startsWith(SYMBOLS) || path.startsWith(CACHE) || path == ProjectHead.FILE
        if (isTaken) notCarried += NotCarried(path, "The file is where dittoTRACE keeps files of its own")
        return !isTaken
    }

    private fun schematic(board: Board?): Schematic? {
        val loaded = loadSchematicProject(from.schematic ?: return null, from.settingsFile, from.files::get) ?: return null
        for (problem in loaded.problems) {
            when (problem) {
                is FileProblem.Unreadable -> throw ProjectError("${problem.path}: ${problem.error.message}", problem.error)
                is FileProblem.Loop -> notCarried += NotCarried(problem.path, "The sheet shows itself")
                is FileProblem.Warning -> notCarried += NotCarried(problem.path, problem.text)
                is FileProblem.Missing -> Unit
            }
        }
        replaced += loaded.schematic.files.keys
        val schematic = loaded.schematic.withoutOtherProjects().withDescriptions()
        schematic.files.keys.sorted().forEach(::newPath)
        val hasPositions = schematic.files.keys.any { "in_pos_files" in from.files.getValue(it).decodeToString() }
        return schematic.withPaths(::newPath).let { if (hasPositions || board == null) it else it.withPositionsOf(board) }
    }

    /** The path in the project for the sheet at [path]. */
    private fun newPath(path: String): String = paths.getOrPut(path) {
        val base = SCHEMATIC + path.removePrefix(SCHEMATIC).substringBeforeLast('.')
        generateSequence(1) { it + 1 }.map { (if (it == 1) base else "$base-$it") + ".${ProjectHead.EXTENSION}" }
            .first { new -> paths.values.none { it.equals(new, ignoreCase = true) } }
    }

    /** Sheets can say what they are in other projects of KiCad that show them too. A project of dittoTRACE has its files for itself. */
    private fun Schematic.withoutOtherProjects(): Schematic {
        val own = tops.mapTo(HashSet()) { it.id }
        return withFiles(
            files.mapValues { (path, sheet) ->
                val projects = HashSet<String>()
                fun isOwn(place: UuidPath, project: String): Boolean {
                    if (place.steps.firstOrNull() in own) return true
                    if (project.isNotEmpty() && project != settings.project) projects += project
                    return false
                }
                val kept = sheet.mapItems { item ->
                    when (item) {
                        is Symbol -> item.copy(instances = item.instances.filter { isOwn(it.path, it.project) })
                        is Sheet -> item.copy(instances = item.instances.filter { isOwn(it.path, it.project) })
                        is RuleArea -> item.copy(instances = item.instances.filter { isOwn(it.path, it.project) })
                        else -> item
                    }
                }
                projects.sorted().mapTo(notCarried) {
                    NotCarried(path, "The sheet is also in the project $it, and what its parts are called there stays behind")
                }
                kept
            },
        )
    }

    /**
     * This where symbols say themselves what they are, which before KiCad 8 only their library symbols did.
     * Without it, every part of the board would seem to lose its description.
     */
    private fun Schematic.withDescriptions(): Schematic = withFiles(
        files.mapValues { (path, sheet) ->
            if ("\"$DESCRIBED\"" in from.files.getValue(path).decodeToString()) return@mapValues sheet
            sheet.mapItems { item ->
                if (item !is Symbol) return@mapItems item
                val field = sheet.librarySymbol(item)?.field(FieldKind.DESCRIPTION)?.takeIf { it.text.isNotEmpty() }
                val own = field?.copy(at = item.at, isVisible = false) ?: return@mapItems item
                item.copy(fields = (item.fields.filter { it.kind != own.kind } + own).fixedFirst())
            }
        },
    )

    /** This where symbols are left out of the files for placement as their parts on the [board] are. Before version 11 only boards said so. */
    private fun Schematic.withPositionsOf(board: Board): Schematic {
        val leftOut = board.all<Footprint>().filter { Footprint.Attribute.NOT_IN_POSITION_FILES in it.attributes }
            .mapNotNullTo(HashSet()) { it.origin.path.steps.lastOrNull() }
        if (leftOut.isEmpty()) return this
        return withFiles(
            files.mapValues { (_, sheet) ->
                sheet.mapItems { item ->
                    if (item !is Symbol || item.id !in leftOut) return@mapItems item
                    item.copy(attributes = item.attributes.copy(isExcludedFromPositions = true))
                }
            },
        )
    }

    /** This where parts name the files of their sheets as these are called now. */
    private fun Board.withSheets(): Board = edited {
        items.forEach { handle, item ->
            val new = (item as? Footprint)?.let { paths[it.origin.sheetFile] } ?: return@forEach
            val text = new.removePrefix(SCHEMATIC)
            set(handle, item.copy(origin = item.origin.copy(sheetFile = text)))
        }
    }
}

/** What the field with a symbol's description is called, in files too. */
private const val DESCRIBED = "Description"

/** Whether all areas that are to be filled are. */
private fun Board.isFilled(): Boolean = all<Zone>().all { it.isFilled || it.rule != null || !it.isOnCopper }

private inline fun <T> inKicadFile(path: String, read: () -> T): T = try {
    read()
} catch (error: SyntaxError) {
    throw ProjectError("$path: ${error.message}", error)
}

private const val NETS = "net_settings"
