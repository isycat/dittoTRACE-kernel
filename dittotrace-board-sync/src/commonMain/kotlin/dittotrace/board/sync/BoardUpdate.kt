package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.editing.FootprintExchange
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Severity
import dittotrace.model.Uuid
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

    /** How a field looks that a footprint did not have. */
    val fieldFormat: TextFormat = USUAL_FORMAT,
    val exchange: FootprintExchange = FootprintExchange(alignsPads = true),
)

/** A line about something that an update did or could not do. What it did is of severity [Severity.IGNORED]. */
data class UpdateNote(val severity: Severity, val text: String)

/** A board after an update, what was done, and the ids of the footprints that are new. */
class BoardUpdate(val board: Board, val notes: List<UpdateNote>, val added: List<Uuid>) {
    val errorCount: Int get() = notes.count { it.severity == Severity.ERROR }
    val warningCount: Int get() = notes.count { it.severity == Severity.WARNING }
}

/**
 * This board as [netlist], that of its schematic, says it is to be: with a footprint for each part, joined to the nets of its pins.
 * Footprints come from [libraries]. The board itself stays as it is, so the result can be looked at first and be left.
 */
fun Board.updated(
    netlist: Netlist,
    libraries: FootprintLibraries,
    options: BoardUpdateOptions = BoardUpdateOptions(),
    random: Random = Random.Default,
): BoardUpdate = BoardUpdater(this, Design(netlist), libraries, options, random).run()

/** What the parts of an update share: the notes, and the nets of the board under change. */
internal class UpdateLog(board: Board, val design: Design) {
    private val old = board.nets
    val notes = ArrayList<UpdateNote>()
    var nets = board.nets
        private set

    /** What became of a net that pads were on, by name. */
    val renamed = HashMap<String, String>()

    fun did(text: String) {
        notes += UpdateNote(Severity.IGNORED, text)
    }

    fun warn(text: String) {
        notes += UpdateNote(Severity.WARNING, text)
    }

    fun fail(text: String) {
        notes += UpdateNote(Severity.ERROR, text)
    }

    /** The handle of the net called [name], which is made where the board does not have it. */
    fun net(name: String): Int = nets.find(name) ?: run {
        did("Added net $name.")
        nets = nets.edited { named(name) }
        checkNotNull(nets.find(name))
    }

    /** The name of a net of the board as it was. */
    fun oldName(net: Int): String = old.name(net)
}

/** A footprint under the handle it has on the board; null for a new one. */
internal class Slot(val handle: Int?, var footprint: Footprint)
