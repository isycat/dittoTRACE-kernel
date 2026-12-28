package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Zone
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.checks.Violation
import dittotrace.board.editing.withoutUnusedNets
import dittotrace.board.format.BoardContents
import dittotrace.board.members
import dittotrace.board.sync.BoardScope
import dittotrace.board.sync.BoardUpdate
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.board.sync.ChangeId
import dittotrace.board.sync.boardNetlist
import dittotrace.board.sync.differences
import dittotrace.board.sync.updated
import dittotrace.expressions.Surroundings
import dittotrace.model.LayerSet
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistSource
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.toFreeze

/** What of a board its copy starts with. */
data class BoardCopy(
    /** The parts where they are. */
    val parts: Boolean = true,

    /** Tracks, vias, zones and other copper. */
    val copper: Boolean = true,

    /** The outline, texts and other drawings. */
    val drawings: Boolean = true,

    /** The layers, what the board is made of, and its rules. */
    val rules: Boolean = true,
)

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

private fun BoardCopy.has(item: BoardItem) = when {
    item is Group || item is Constraint -> true
    item is Footprint -> parts
    item is Generator || item.layers.intersects(LayerSet.ALL_COPPER) -> copper
    else -> drawings
}

private fun Board.only(copy: BoardCopy): Board {
    val kept = HashMap<Int, BoardItem>()
    items.forEach { handle, item -> if (copy.has(item)) kept[handle] = item }
    dropEmpty(kept)
    val changed = edited {
        items.forEach { handle, item ->
            val new = kept[handle]
            if (new == null) {
                remove(handle)
            } else if (new !== item) {
                set(handle, new)
            }
        }
    }
    return changed.withoutUnusedNets()
}

/** Takes groups with nothing in them from [kept], and constraints that lack an item. A group can be all that another one has. */
private fun dropEmpty(kept: HashMap<Int, BoardItem>) {
    do {
        val ids = kept.values.flatMapTo(HashSet()) { item -> if (item is Footprint) item.ids() else listOf(item.id) }
        val gone = kept.filter { (_, item) ->
            when (item) {
                is Group -> item.members.none(ids::contains)
                is Constraint -> item.members.any { it.id !in ids }
                else -> false
            }
        }
        kept -= gone.keys
        for ((handle, item) in kept) if (item is Group) kept[handle] = item.copy(members = item.members.filter(ids::contains))
    } while (gone.isNotEmpty())
}

private fun Footprint.ids() = listOf(id) + fields.map { it.text.id } + pads.map { it.id } + drawings.map { it.id } + zones.map { it.id }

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
    if (changed.isLocked && !opened.hasCopper && opened.board.all<Zone>().any { it.rule == null && it.isOnCopper }) {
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

/** What [board] has of the design. Variants that other boards are laid out for are not built on one that is for all variants. */
fun Project.scopeOf(board: ProjectBoard): BoardScope {
    val elsewhere = head.boards.filter { it.file != board.file }.mapNotNullTo(HashSet()) { it.scope.variant.ifEmpty { null } }
    return if (board.scope.variant.isEmpty() && elsewhere.isNotEmpty()) board.scope.copy(elsewhere = elsewhere) else board.scope
}

/** Where [board] is not as the schematic says; null for one that is locked, which does not have to be. */
class BoardState(val board: ProjectBoard, val differences: List<Violation>?) {
    /** Whether the board waits to be updated from the schematic. */
    val isBehind: Boolean get() = !differences.isNullOrEmpty()
}

/** Compares [boards] with the schematic of [source], as after one of them has changed it. */
fun Project.compared(source: NetlistSource, world: Surroundings, boards: List<ProjectBoard> = head.boards): List<BoardState> {
    val netlists = Netlists(source)
    return boards.map { board ->
        BoardState(board, if (board.isLocked) null else differences(openBoard(board, world).rules, netlists.of(scopeOf(board))))
    }
}

/**
 * Updates each of [boards] from the schematic of [source] with one set of [options]. Locked boards are left out. The project stays as it
 * is, so the results can be looked at before [withBoards] saves them. Only the changes that are [chosen] for a board are made to it.
 */
fun Project.updated(
    source: NetlistSource,
    libraries: FootprintLibraries,
    options: BoardUpdateOptions = BoardUpdateOptions(),
    boards: List<ProjectBoard> = head.boards,
    chosen: (ProjectBoard, ChangeId) -> Boolean = { _, _ -> true },
): Map<ProjectBoard, BoardUpdate> {
    val netlists = Netlists(source)
    val updates = LinkedHashMap<ProjectBoard, BoardUpdate>()
    for (board in boards) {
        if (board.isLocked) continue
        val design = netlists.of(scopeOf(board))
        updates[board] = readBoard(board).updated(design, libraries, options) { chosen(board, it) }
    }
    return updates
}

/** The netlists for boards, of which most have the same scope. */
private class Netlists(private val source: NetlistSource) {
    private val known = HashMap<BoardScope, Netlist>()

    fun of(scope: BoardScope) = known.getOrPut(scope) { source.boardNetlist(scope) }
}
