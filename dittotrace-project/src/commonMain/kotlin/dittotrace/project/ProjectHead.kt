package dittotrace.project

import dittotrace.board.sync.BoardScope
import dittotrace.files.Json
import dittotrace.files.LibraryTable
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Uuid
import dittotrace.schematic.NetChain
import dittotrace.schematic.checks.Exclusion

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
) {
    private val base get() = file.substringBeforeLast('.')

    /** The path of the file with the copper of a locked board, which stays with the board for good. */
    val fillFile: String get() = "$base.fill"

    /** The path of the file with the copper that can be worked out again, which saves the time for that. */
    val cacheFile: String get() = "$CACHE${base.removePrefix(BOARDS)}.copper"
}

/** A sheet at the top of the schematic. It is called [ROOT] where there is but one. The [id] is null where it is that which its file says. */
data class ProjectSheet(val file: String, val name: String = ROOT, val page: String = "1", val id: Uuid? = null)

internal const val ROOT = "Root"

/** What a project consists of, and what its schematic and its boards share. This is what its own file, [FILE], says. */
data class ProjectHead(
    val name: String,

    /** The sheets at the top of the schematic. There are none where there is no schematic. */
    val sheets: List<ProjectSheet> = emptyList(),

    /** The boards in the order in which they are shown. */
    val boards: List<ProjectBoard> = emptyList(),

    /** The settings of the schematic and those that all boards share, in the form of a `.kicad_pro` file. */
    val settings: Json.Object = Json.Object(emptyMap()),

    /** The faults of the schematic that are accepted. */
    val accepted: List<Exclusion> = emptyList(),
    val netChains: List<NetChain> = emptyList(),

    /** The files that the schematic carries with it. */
    val embedded: EmbeddedFiles = EmbeddedFiles.NONE,

    /** The libraries that the project adds to those of the user, one table for each kind. */
    val libraries: List<LibraryTable> = emptyList(),

    /** Files outside of the project's own folders that belong to it, as its file lists them. */
    internal val attached: List<String> = emptyList(),
) {
    fun board(file: String): ProjectBoard? = boards.find { it.file == file }

    companion object {
        const val EXTENSION: String = "dittotrace"

        /** The name of the project's own file in its directory. */
        const val FILE: String = "project.$EXTENSION"
    }
}

/** The folders of a project, each with a `/` at its end. Those that are not here belong to the user. */
internal const val SCHEMATIC = "schematic/"
internal const val BOARDS = "boards/"
internal const val FOOTPRINTS = "parts/footprints/"
internal const val SYMBOLS = "parts/symbols/"
internal const val PARTS = "parts/"
internal const val FILES = "files/"
internal const val LIBRARIES = "libraries/"
internal const val CACHE = ".cache/"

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

/** Stops where two of [paths] differ only in capitals, as they are one file on many systems. */
internal fun checkApart(paths: Iterable<String>) {
    val seen = HashMap<String, String>()
    for (path in paths) {
        val other = seen.put(path.lowercase(), path)
        if (other != null) refuse(if (other == path) "The file has $path twice" else "$other and $path differ only in capitals")
    }
}
