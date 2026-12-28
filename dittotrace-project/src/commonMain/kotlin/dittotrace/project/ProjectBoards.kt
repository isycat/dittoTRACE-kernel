package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.Zone
import dittotrace.board.format.BoardContents
import dittotrace.board.sync.BoardScope
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.toFreeze

private const val LONGEST_NAME = 40

/** A name for the files of what is called [name]: ASCII letters and digits in lower case, with `-` for all else. */
internal fun fileNameOf(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(LONGEST_NAME).trimEnd('-')
    .ifEmpty { "board" }.let { if (isSafePath(it)) it else "$it-board" }

/** The path for the file of a new board that is called [name]. */
private fun Project.freeFile(name: String): String {
    val taken = files.keys.mapTo(HashSet()) { it.lowercase() }
    val base = fileNameOf(name)
    return generateSequence(1) { it + 1 }.map {
        BOARDS + (
            if (it ==
                1
            ) {
                base
            } else {
                "$base-$it"
            }
            ) + ".${ProjectHead.EXTENSION}"
    }.first { it !in taken }
}

private fun Project.checkName(name: String, except: ProjectBoard? = null) {
    if (name.isBlank()) refuse("The board has no name")
    if (head.boards.any { it.file != except?.file && it.name.equals(name, ignoreCase = true) }) refuse("There is a board $name")
}

/** The board of the project that is as [board] in this, or a [ProjectError]. */
private fun Project.known(board: ProjectBoard): ProjectBoard = head.board(board.file) ?: refuse("The project has no board ${board.name}")

/** This with one more board, the last in order, that is called [name] and starts as [content] with [settings] of its own. */
fun Project.withNewBoard(
    name: String,
    content: Board = Board(),
    scope: BoardScope = BoardScope.WHOLE,
    settings: BoardSettings = BoardSettings(),
): Project = withNewBoard(ProjectBoard(freeFile(name), name, scope), BoardContents(content, settings), hasCopper = true)

/** This with one more board that is called [name], for which all is known. */
internal fun Project.withNewBoard(name: String, contents: BoardContents, hasCopper: Boolean): Project =
    withNewBoard(ProjectBoard(freeFile(name), name), contents, hasCopper)

private fun Project.withNewBoard(board: ProjectBoard, contents: BoardContents, hasCopper: Boolean): Project {
    checkName(board.name)
    return withContents(mapOf(board to contents), head.copy(boards = head.boards + board)) { hasCopper }
}

/** This with a copy of [original] as one more board, the last in order, that is called [name] and not locked. */
fun Project.withCopy(original: ProjectBoard, name: String, copy: BoardCopy = BoardCopy()): Project {
    val from = known(original)
    val board = ProjectBoard(freeFile(name), name, from.scope)
    if (!copy.rules) {
        if (copy.parts || copy.copper || copy.drawings) refuse("What is on a board can only be copied with its layers")
        return withNewBoard(board, BoardContents(Board()), hasCopper = true)
    }
    val opened = opened(from)
    val settings = opened.contents.settings
    if (copy != BoardCopy()) return withNewBoard(board, BoardContents(opened.board.only(copy), settings), hasCopper = false)
    return withNewBoard(board, BoardContents(opened.board, settings, opened.contents.accepted), isCopperAsShared(from))
}

/** Whether the copper of [board] is there, and what all boards share now has no other effect on it. */
private fun Project.isCopperAsShared(board: ProjectBoard): Boolean =
    hasCopper(board) && opened(board).contents.frozen.let { it == null || it == head.settings.toFreeze() }

/** This without [board] and the files that are only its own. */
fun Project.withoutBoard(board: ProjectBoard): Project {
    val gone = known(board)
    val less = readAnew(head.copy(boards = head.boards - gone), files - setOf(gone.file, gone.fillFile, gone.cacheFile))
    return less.withContents(emptyMap()) { true }
}

/** This with the board of the same file as [changed] called, scoped and locked as that says. */
fun Project.withChanged(changed: ProjectBoard): Project {
    val before = known(changed)
    if (changed.name != before.name) checkName(changed.name, before)
    val after = head.copy(boards = head.boards.map { if (it.file == changed.file) changed else it })
    if (changed.isLocked == before.isLocked) return with(after)
    val opened = opened(before)
    val isUnfilled = !opened.hasCopper && opened.board.all<Zone>().any { it.rule == null && it.isOnCopper }
    if (changed.isLocked && isUnfilled) {
        refuse("The areas of the board ${before.name} have to be filled before it is locked")
    }
    val frozen = if (changed.isLocked) head.settings.toFreeze() else null
    val contents = with(opened.contents) { BoardContents(board, settings, accepted, frozen) }
    val hasCopper = isCopperAsShared(before)
    return withContents(mapOf(changed to contents), after) { hasCopper }
}

/** This with [board] at the place [to] in the order of the boards. */
fun Project.withMoved(board: ProjectBoard, to: Int): Project {
    val moved = known(board)
    val others = head.boards - moved
    val at = to.coerceIn(0, others.size)
    return with(head.copy(boards = others.take(at) + moved + others.drop(at)))
}

/** This where the boards for the [variant] of the design are for the one called [to], as after that is renamed. */
fun Project.withVariantRenamed(variant: String, to: String): Project = with(
    head.copy(boards = head.boards.map { if (it.scope.variant == variant) it.copy(scope = it.scope.copy(variant = to)) else it }),
)
