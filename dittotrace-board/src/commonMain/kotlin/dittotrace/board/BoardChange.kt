package dittotrace.board

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.model.Command
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Outcome

/** What there was in one place, and what there is instead. */
data class Swap<out T>(val before: T, val after: T)

/** What of a board that is not one of its items is another now; null for what stays. */
data class FrameChange(
    val nets: Swap<Nets>? = null,
    val layers: Swap<BoardLayers>? = null,
    val setup: Swap<BoardSetup>? = null,
    val paper: Swap<Paper>? = null,
    val titleBlock: Swap<TitleBlock>? = null,
    val variables: Swap<Map<String, String>>? = null,
    val variants: Swap<Map<String, String>>? = null,
    val embedded: Swap<EmbeddedFiles>? = null,
) {
    /** Whether [board] still has all that is to be replaced. */
    internal fun fits(board: Board): Boolean = (nets == null || nets.before.isSameAs(board.nets)) &&
        layers.fits(board.layers) && setup.fits(board.setup) && paper.fits(board.paper) && titleBlock.fits(board.titleBlock) &&
        variables.fits(board.variables) && variants.fits(board.variants) && embedded.fits(board.embedded)

    private fun <T> Swap<T>?.fits(now: T): Boolean = this == null || before == now

    internal fun applyTo(board: Board): Board = board.copy(
        nets = nets?.after ?: board.nets,
        layers = layers?.after ?: board.layers,
        setup = setup?.after ?: board.setup,
        paper = paper?.after ?: board.paper,
        titleBlock = titleBlock?.after ?: board.titleBlock,
        variables = variables?.after ?: board.variables,
        variants = variants?.after ?: board.variants,
        embedded = embedded?.after ?: board.embedded,
    )

    internal companion object {
        /** What is different in [after], or null where nothing is. */
        fun between(before: Board, after: Board): FrameChange? = FrameChange(
            if (before.nets.isSameAs(after.nets)) null else Swap(before.nets, after.nets),
            swap(before.layers, after.layers),
            swap(before.setup, after.setup),
            swap(before.paper, after.paper),
            swap(before.titleBlock, after.titleBlock),
            swap(before.variables, after.variables),
            swap(before.variants, after.variants),
            swap(before.embedded, after.embedded),
        ).takeIf { it != FrameChange() }

        private fun <T> swap(before: T, after: T): Swap<T>? = if (before == after) null else Swap(before, after)
    }
}

private fun Nets.isSameAs(other: Nets): Boolean {
    var isSame = true
    table.changesSince(other.table) { _, before, after -> isSame = isSame && before == after }
    return isSame
}

/**
 * What work on a board has changed, item by item, to be done to the board as one step that can be undone. This is how all that
 * needs more than the board gets on it: routes, fills, teardrops, what a generator makes, a layout that is repeated, the update from
 * a schematic, or a drag that is over. Such work can go on while the board is edited; it is refused where those edits are in its way.
 */
data class BoardChange(
    override val name: String,
    /** By handle, with null for what is not there. */
    val items: Map<Int, Swap<BoardItem?>>,
    val frame: FrameChange? = null,
) : Command<Board> {
    override fun applyTo(design: Board): Outcome<Board> {
        val changed = items.filter { (handle, swap) -> swap.before != null && design.items.find(handle) != swap.before }.keys
        val ids = items.values.mapNotNullTo(HashSet()) { it.before?.id }
        val twins = items.values.mapNotNull { swap -> swap.after?.id?.takeIf { it !in ids }?.let(design.handles::get) }
        return when {
            changed.isNotEmpty() -> Outcome.Refused("Some items are not what they were", changed.sorted())
            twins.isNotEmpty() -> Outcome.Refused("Some items are on the board already", twins.sorted())
            frame?.fits(design) == false -> Outcome.Refused("The board is not what it was")
            else -> Outcome.Done(changed(design))
        }
    }

    private fun changed(board: Board): Board {
        if (items.isEmpty()) return frame?.applyTo(board) ?: board
        // Other items can have got the handles of the new ones in the meantime.
        val areFree = items.all { (handle, swap) -> swap.before != null || handle >= board.items.end }
        val new = board.edited {
            for ((handle, swap) in items) {
                val after = swap.after
                when {
                    after == null -> remove(handle)
                    swap.before != null || areFree -> put(handle, after)
                    else -> add(after)
                }
            }
        }
        return frame?.applyTo(new) ?: new
    }
}

/** What makes [after] of this board. */
fun Board.changeTo(after: Board, name: String): BoardChange {
    val items = LinkedHashMap<Int, Swap<BoardItem?>>()
    after.items.changesSince(this.items) { handle, before, now -> if (before != now) items[handle] = Swap(before, now) }
    return BoardChange(name, items, FrameChange.between(this, after))
}
