package dittotrace.project

import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.checks.Violation
import dittotrace.board.project.BoardDefaults
import dittotrace.board.project.styledBy
import dittotrace.board.sync.Answer
import dittotrace.board.sync.BoardScope
import dittotrace.board.sync.BoardUpdate
import dittotrace.board.sync.BoardUpdateOptions
import dittotrace.board.sync.ChangeId
import dittotrace.board.sync.EntryOfNet
import dittotrace.board.sync.QuestionId
import dittotrace.board.sync.boardNetlist
import dittotrace.board.sync.differences
import dittotrace.board.sync.isAsIn
import dittotrace.board.sync.matched
import dittotrace.board.sync.namedNets
import dittotrace.board.sync.neverMatched
import dittotrace.board.sync.updated
import dittotrace.board.sync.withNetsRenamed
import dittotrace.expressions.Surroundings
import dittotrace.model.Lookup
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
        val styled = if (options.stylesFootprints) libraries.styledBy(BoardDefaults.of(boardSettings(board))) else libraries
        updates[board] = readBoard(board).updated(design, styled, options, answers = answers[board].orEmpty()) { chosen(board, it) }
    }
    return updates
}

/**
 * What the design says of single nets by names that are those of others after [updates]. [withUpdates] takes the old names of those for
 * which it is to go with the net.
 */
fun Project.entriesOfReusedNames(updates: Map<ProjectBoard, BoardUpdate>): List<EntryOfNet> {
    val schematic = loadSchematic() ?: return emptyList()
    val said = schematic.namedNets()
    val classes = schematic.settings.netClasses
    return updates.values.flatMap { it.renamed }.distinct().filter { it.isNameUsed && it.old in said }.map { (old, new) ->
        EntryOfNet(
            old,
            new,
            classes.patterns.filter { it.net == old }.map { it.className },
            old in classes.netColors,
            schematic.netChains.find { old in it.nets }?.name,
        )
    }
}

/**
 * This with what [updates] made of its boards, and with those leaving out the parts that a person has said to leave out. What the design
 * says of single nets goes with those that are called otherwise, unless another has the name now and is not one of [moved]. Copper that
 * was filled before is not up to date then.
 */
fun Project.withUpdates(updates: Map<ProjectBoard, BoardUpdate>, moved: Set<String> = emptySet()): Project {
    val scoped = updates.entries.filter { it.value.leavesOut.isNotEmpty() }
        .map { (board, update) -> board.copy(scope = board.scope.copy(leftOut = board.scope.leftOut + update.leavesOut)) }
    val saved = withBoards(updates.mapValues { it.value.board }, filled = false)
    val named = scoped.fold(saved, Project::withChanged)
    val renamed = updates.values.flatMap { it.renamed }.filter { !it.isNameUsed || it.old in moved }.associate { it.old to it.new }
    val before = if (renamed.isEmpty()) null else named.loadSchematic()
    val after = before?.withNetsRenamed(renamed)
    return if (after == null || after === before) named else named.withSchematic(after)
}

/**
 * This where boards that are not as the schematic of [source] says are marked as never matched, as after they came from another program:
 * nobody knows then which of the two is right.
 */
fun Project.withUnmatchedMarked(source: NetlistSource): Project {
    val netlists = Netlists(source)
    val other = head.boards.filter { !it.isLocked }.associateWith { readBoard(it) }
        .filter { (board, content) -> !content.isAsIn(netlists.of(scopeOf(board))) }
    return if (other.isEmpty()) this else withBoards(other.mapValues { it.value.neverMatched() }, other.keys.all(::hasCopper))
}

/** The boards of this as ones that have matched the schematic of [source], which has just taken something from them. */
fun Project.withMatched(source: NetlistSource, boards: List<ProjectBoard> = head.boards): Project {
    val netlists = Netlists(source)
    val matched = boards.filter { !it.isLocked }.associateWith { board ->
        readBoard(board).let { it to it.matched(netlists.of(scopeOf(board))) }
    }.filterValues { (before, after) -> before.taken.isOtherwiseOn(before) || after.taken.isOtherwiseOn(after) }
    return if (matched.isEmpty()) this else withBoards(matched.mapValues { it.value.second }, matched.keys.all(::hasCopper))
}

/** These, whose footprints have taken over what a board has them take of its [defaults]. */
private fun FootprintLibraries.styledBy(defaults: BoardDefaults): FootprintLibraries {
    if (defaults.restyled.isEmpty()) return this
    return FootprintLibraries { id ->
        when (val found = find(id)) {
            is Lookup.Found -> Lookup.Found(found.item.styledBy(defaults))
            else -> found
        }
    }
}

/** The netlists for boards, of which most have the same scope. */
private class Netlists(private val source: NetlistSource) {
    private val known = HashMap<BoardScope, Netlist>()

    fun of(scope: BoardScope) = known.getOrPut(scope) { source.boardNetlist(scope) }
}
