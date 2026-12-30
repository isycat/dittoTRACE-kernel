package dittotrace.project

import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.checks.Violation
import dittotrace.board.sync.Answer
import dittotrace.board.sync.BoardScope
import dittotrace.board.sync.BoardUpdate
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.board.sync.ChangeId
import dittotrace.board.sync.QuestionId
import dittotrace.board.sync.boardNetlist
import dittotrace.board.sync.differences
import dittotrace.board.sync.updated
import dittotrace.expressions.Surroundings
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistSource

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
 * is, so the results can be looked at before [withBoards] saves them. Only the changes that are [chosen] for a board are made to it, and
 * [answers] are what a person has said to the questions about it.
 */
fun Project.updated(
    source: NetlistSource,
    libraries: FootprintLibraries,
    options: BoardUpdateOptions = BoardUpdateOptions(),
    boards: List<ProjectBoard> = head.boards,
    answers: Map<ProjectBoard, Map<QuestionId, Answer>> = emptyMap(),
    chosen: (ProjectBoard, ChangeId) -> Boolean = { _, _ -> true },
): Map<ProjectBoard, BoardUpdate> {
    val netlists = Netlists(source)
    val updates = LinkedHashMap<ProjectBoard, BoardUpdate>()
    for (board in boards) {
        if (board.isLocked) continue
        val design = netlists.of(scopeOf(board))
        updates[board] = readBoard(board).updated(design, libraries, options, answers = answers[board].orEmpty()) { chosen(board, it) }
    }
    return updates
}

/** The netlists for boards, of which most have the same scope. */
private class Netlists(private val source: NetlistSource) {
    private val known = HashMap<BoardScope, Netlist>()

    fun of(scope: BoardScope) = known.getOrPut(scope) { source.boardNetlist(scope) }
}
