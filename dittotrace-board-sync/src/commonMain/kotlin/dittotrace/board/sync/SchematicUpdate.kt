package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.model.Severity
import dittotrace.netlist.NetlistSource
import dittotrace.schematic.Schematic
import kotlin.random.Random

/** What an update of a schematic from its board may change. */
data class SchematicUpdateOptions(
    /** Whether a footprint belongs to the symbol that it names, and not to that of the same reference. */
    val matchesBySymbol: Boolean = true,
    val updatesReferences: Boolean = true,
    val updatesFootprints: Boolean = true,
    val updatesValues: Boolean = true,
    val updatesAttributes: Boolean = true,
    val updatesFields: Boolean = false,
    val updatesNets: Boolean = false,

    /** Whether units take each other's place, and not each other's nets, where the board has exchanged them. */
    val swapsUnits: Boolean = true,

    /** Whether pins of a symbol take each other's place, and not each other's nets, where the board has exchanged them. */
    val swapsPins: Boolean = false,

    /** The size of the text of new labels. */
    val labelSize: Int = 12_700,

    /**
     * What the board has of the design. Parts that it leaves out are not missed, and what is other on a board that is laid out for one
     * variant is only told to that variant.
     */
    val scope: BoardScope = BoardScope.WHOLE,
)

/** A schematic after an update, and what was done. */
class SchematicUpdate(val schematic: Schematic, val notes: List<UpdateNote>) {
    val changeCount: Int get() = notes.count { it.severity == Severity.IGNORED }
    val errorCount: Int get() = notes.count { it.severity == Severity.ERROR }
}

/**
 * The schematic of this with what was changed on its [board]. This itself stays as it is, so the result can be looked at first and be
 * left. Only what is [chosen] of the [changes] is done.
 */
fun NetlistSource.updatedFrom(
    board: Board,
    options: SchematicUpdateOptions = SchematicUpdateOptions(),
    random: Random = Random.Default,
    chosen: (ChangeId) -> Boolean = { true },
): SchematicUpdate = SchematicUpdater(this, board, options, random, chosen).run()
