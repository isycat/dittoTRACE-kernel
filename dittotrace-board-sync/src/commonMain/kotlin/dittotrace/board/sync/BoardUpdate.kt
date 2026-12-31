package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.ChangesWhatWasTaken
import dittotrace.board.Footprint
import dittotrace.board.Taken
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.editing.FootprintExchange
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Lookup
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.Netlist
import kotlin.random.Random

private val USUAL_FORMAT = TextFormat(size = Point(1_000_000, 1_000_000), thickness = 150_000, isKeptUpright = true)

/** What an update of a board from its schematic may change. */
data class BoardUpdateOptions(
    /** Whether a footprint belongs to the symbol that it names, and not to that of the same reference. */
    val matchesBySymbol: Boolean = true,

    /** Whether a footprint gives way to the one that its symbol asks for. */
    val exchangesFootprints: Boolean = true,
    val removesUnusedFootprints: Boolean = false,
    val changesLockedFootprints: Boolean = false,
    val updatesFields: Boolean = true,

    /** Whether fields that the symbol does not have go away. */
    val removesExtraFields: Boolean = false,
    val updatesGroups: Boolean = false,

    /** Whether what was changed on the board goes back to what the schematic says, and parts that were taken off it come again. */
    val overridesBoard: Boolean = false,

    /** How a field looks that a footprint did not have. */
    val fieldFormat: TextFormat = USUAL_FORMAT,
    val exchange: FootprintExchange = FootprintExchange(alignsPads = true, keepsFields = true),

    /** Whether footprints take the looks that the settings of the project have for them, which a board by itself doesn't know. */
    val stylesFootprints: Boolean = true,
)

/**
 * A board after an update, what was done, and the ids of the footprints that are new. What hangs on the questions that are [open] is
 * left as it was, as only a person can answer them, so the board is not as its schematic says while there are any.
 */
class BoardUpdate(
    val board: Board,
    val notes: List<UpdateNote>,
    val added: List<Uuid>,
    val open: List<Question> = emptyList(),

    /** What was changed on the board since it last matched. The update leaves it, and the schematic can take it. */
    val ofBoard: List<SingleChange> = emptyList(),

    /** The parts that a person has said the board is to be without, which its scope has to say from now on. */
    val leavesOut: Set<UuidPath> = emptySet(),

    /** The nets that are called otherwise since. */
    val renamed: List<NetRename> = emptyList(),
) {
    val errorCount: Int get() = notes.count { it.severity == Severity.ERROR }
    val warningCount: Int get() = notes.count { it.severity == Severity.WARNING }
}

/**
 * This board as [netlist], that of its schematic, says it is to be: with a footprint for each part, joined to the nets of its pins.
 * Footprints come from [libraries]. The board itself stays as it is, so the result can be looked at first and be left. Only what is
 * [chosen] of the [changes] is done, with what follows from it. The [answers] are to questions that the same update has left open without
 * them, or that come up with the answers to others.
 */
fun Board.updated(
    netlist: Netlist,
    libraries: FootprintLibraries,
    options: BoardUpdateOptions = BoardUpdateOptions(),
    random: Random = Random.Default,
    answers: Map<QuestionId, Answer> = emptyMap(),
    chosen: (ChangeId) -> Boolean = { true },
): BoardUpdate {
    val design = Design(netlist)
    var given = AnsweredBoard(this, answers, design.nets)
    while (true) {
        val authors = Authors(given.board, answers, options.overridesBoard)
        val log = UpdateLog(given.board, design, chosen)
        given.texts.forEach(log::did)
        val update = BoardUpdater(given, log, authors, libraries, options, random).run()
        given = given.with(update.open) ?: return update
    }
}

/** What the parts of an update share: the notes, and the nets of the board under change. */
internal class UpdateLog(board: Board, val design: Design, chosen: (ChangeId) -> Boolean) : UpdateNotes(chosen) {
    private val old = board.nets
    var nets = board.nets
        private set

    /** A new net called [name], which no net of the board may be. */
    fun addNet(name: String): Int {
        check(nets.find(name) == null) { "the board has a net $name" }
        did("Added net $name.")
        nets = nets.edited { named(name) }
        return checkNotNull(nets.find(name))
    }

    /** Takes [gone] off the board and calls others as [names] says. Nothing may be on those that go. */
    fun changeNets(gone: Set<Int>, names: Map<Int, String>) {
        nets = nets.edited {
            gone.forEach(::remove)
            rename(names)
        }
    }

    /** The name of a net of the board as it was. */
    fun oldName(net: Int): String = old.name(net)
}

/** A footprint under the handle it has on the board; null for a new one, which came with the change [adding]. */
internal class Slot(val handle: Int?, var footprint: Footprint, val adding: ChangeId? = null)

/**
 * This board as one that has matched [netlist] with all that it has in common with it. What the two have otherwise is still there. To be
 * called when the schematic has taken something from the board, so that later changes of the schematic are told from those of the board.
 */
@OptIn(ChangesWhatWasTaken::class)
fun Board.matched(netlist: Netlist): Board {
    val none = FootprintLibraries { Lookup.NoItem }
    val taken = updated(netlist, none) { false }.board.taken
    return if (taken.isKnown || !isAsIn(netlist)) withTaken(taken) else withTaken(taken.known())
}

/** Whether an update from [netlist] would have nothing to do and nothing to ask, nor the schematic anything to take. */
fun Board.isAsIn(netlist: Netlist): Boolean {
    val update = updated(netlist, { Lookup.NoItem })
    return update.notes.changes().isEmpty() && update.open.isEmpty() && update.ofBoard.isEmpty() && lacking(netlist).isEmpty()
}

/** This board as one that never matched its schematic, so that no difference between the two has an author. */
@OptIn(ChangesWhatWasTaken::class)
fun Board.neverMatched(): Board = withTaken(Taken(emptyMap(), nets, isKnown = false))
