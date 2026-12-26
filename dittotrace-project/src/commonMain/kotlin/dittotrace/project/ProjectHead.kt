package dittotrace.project

import dittotrace.board.sync.BoardScope
import dittotrace.files.Json
import dittotrace.files.format
import dittotrace.model.UuidPath
import dittotrace.syntax.SyntaxError

/** Why a project cannot be opened or changed. */
class ProjectError(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun refuse(message: String): Nothing = throw ProjectError(message)

/** One of the boards of a project: a layout of its own of the schematic that all of them share. The path of its [file] tells it from the others. */
data class ProjectBoard(
    val file: String,
    val name: String,

    /** What the board has of the design. [Project.scopeOf] also knows what the other boards are for. */
    val scope: BoardScope = BoardScope.WHOLE,

    /** Whether the board stays as it is, as one that has been made does, whatever becomes of the schematic. */
    val isLocked: Boolean = false,

    /** What a newer version says about it. */
    internal val rest: Map<String, Json> = emptyMap(),
) {
    /** The path of the project file that has the rules of this board, as KiCad looks for it. */
    val settingsFile: String get() = "$base.kicad_pro"

    /** The path of the file with the design rules that were written for this board. */
    val rulesFile: String get() = "$base.kicad_dru"

    private val base get() = file.substringBeforeLast('.')
}

/**
 * What a project consists of. This is the content of its own file, [FILE], which lists what KiCad's files do not say. All paths start at
 * the directory of the project.
 */
data class ProjectHead(
    val name: String,

    /** The project file with the settings of the schematic and those that all boards share. */
    val settings: String,

    /** The file of the first sheet; null where there is no schematic. */
    val schematic: String?,

    /** The boards in the order in which they are shown. */
    val boards: List<ProjectBoard> = emptyList(),

    /** Files that belong to the project though none of its other files names them, such as notes. */
    val attached: List<String> = emptyList(),
    internal val rest: Map<String, Json> = emptyMap(),
) {
    fun board(file: String): ProjectBoard? = boards.find { it.file == file }

    fun toFile(): ByteArray {
        val members = LinkedHashMap(rest)
        members["format"] = Json.Text(FORMAT)
        members["version"] = Json.of(VERSION)
        members["name"] = Json.Text(name)
        members["settings"] = Json.Text(settings)
        schematic?.let { members["schematic"] = Json.Text(it) }
        members["boards"] = Json.Array(boards.map(::json))
        if (attached.isNotEmpty()) members["attached"] = Json.Array(attached.sorted().map(Json::Text))
        return (Json.Object(members).format() + "\n").encodeToByteArray()
    }

    companion object {
        const val EXTENSION: String = "dittotrace"

        /** The usual name of the project's own file. `<name>.dittotrace` is the other one it may have. */
        const val FILE: String = "project.$EXTENSION"
        private const val FORMAT = "dittoTRACE project"
        private const val VERSION = 1
        private val KNOWN = setOf("format", "version", "name", "settings", "schematic", "boards", "attached")
        private val KNOWN_OF_BOARD = setOf("file", "name", "variant", "left_out", "locked")

        /** Whether [file] is a project's own file, and not one with a whole project in it or something else. */
        fun isHead(file: ByteArray): Boolean = file.firstOrNull() == '{'.code.toByte() && objectOf(file)?.text("format") == FORMAT

        private fun objectOf(file: ByteArray): Json.Object? = try {
            Json.parse(file.decodeToString()) as? Json.Object
        } catch (_: SyntaxError) {
            null
        }

        fun parse(file: ByteArray): ProjectHead {
            val json = objectOf(file)?.takeIf { it.text("format") == FORMAT } ?: refuse("This is not the file of a project")
            if ((json.whole("version") ?: 0) > VERSION) refuse("The project is from a newer version of dittoTRACE")
            val boards = json.list("boards").map { (it as? Json.Object)?.let(::board) ?: refuse("The project has a broken board") }
            if (boards.distinctBy { it.file.lowercase() }.size < boards.size) refuse("The project has a board twice")
            return ProjectHead(
                json.text("name").orEmpty(),
                checkedPath(json.text("settings") ?: refuse("The project does not say where its settings are")),
                json.text("schematic")?.let(::checkedPath),
                boards,
                json.list("attached").mapNotNull { (it as? Json.Text)?.value?.let(::checkedPath) },
                json.members - KNOWN,
            )
        }

        private fun board(json: Json.Object): ProjectBoard {
            val file = checkedPath(json.text("file") ?: refuse("The project has a board without a file"))
            val leftOut = json.list("left_out").mapNotNull { (it as? Json.Text)?.value?.let(UuidPath::parse) }
            return ProjectBoard(
                file,
                json.text("name") ?: nameOf(file),
                BoardScope(json.text("variant").orEmpty(), leftOut.toSet()),
                json.flag("locked") ?: false,
                json.members - KNOWN_OF_BOARD,
            )
        }

        private fun json(board: ProjectBoard): Json {
            val members = LinkedHashMap(board.rest)
            members["file"] = Json.Text(board.file)
            members["name"] = Json.Text(board.name)
            if (board.scope.variant.isNotEmpty()) members["variant"] = Json.Text(board.scope.variant)
            if (board.scope.leftOut.isNotEmpty()) {
                members["left_out"] = Json.Array(board.scope.leftOut.map { it.toString() }.sorted().map(Json::Text))
            }
            if (board.isLocked) members["locked"] = Json.Flag(true)
            return Json.Object(members)
        }
    }
}

/** The name of a file without its folders and its extension. */
internal fun nameOf(path: String): String = path.substringAfterLast('/').substringBeforeLast('.')

internal fun checkedPath(path: String): String = if (isSafePath(path)) path else refuse("'$path' is not the path of a file in the project")

/**
 * Whether a file can have this [path] in a project on every system. Projects come from other people, so none may lead out of its directory
 * or to where Git keeps commands.
 */
fun isSafePath(path: String): Boolean = path.isNotEmpty() && path.split('/').all { step ->
    step.isNotEmpty() && step.last() !in ". " && step.none { it < ' ' || it in "\\:*?\"<>|" } &&
        !step.equals(".git", ignoreCase = true) && step.substringBefore('.').trimEnd().uppercase() !in DEVICES
}

/** Names that Windows keeps for devices. */
private val DEVICES = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
