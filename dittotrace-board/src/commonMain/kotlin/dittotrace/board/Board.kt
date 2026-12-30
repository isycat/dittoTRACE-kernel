package dittotrace.board

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Table
import dittotrace.model.Uuid

/** A whole board. */
class Board(
    val items: Table<BoardItem> = Table(),
    val nets: Nets = Nets(),
    val layers: BoardLayers = BoardLayers(),
    val setup: BoardSetup = BoardSetup(),
    val paper: Paper = Paper(Paper.Size.A4),
    val titleBlock: TitleBlock = TitleBlock.NONE,
    /** Texts that others can name. */
    val variables: Map<String, String> = emptyMap(),
    /** The variants of the design, and what they are for. */
    val variants: Map<String, String> = emptyMap(),
    val embedded: EmbeddedFiles = EmbeddedFiles.NONE,
    /** Whether teardrops are only in the zones that were made for them, as in files from before pads could ask for them. */
    val hasOldTeardrops: Boolean = false,
) {
    /** How the board was when it last matched its schematic. */
    var taken: Taken = Taken.AS_IT_IS
        private set

    /** The handles of the items by id. Those in footprints are not among them. */
    val handles: Map<Uuid, Int> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        HashMap<Uuid, Int>().also { map -> items.forEach { handle, item -> map[item.id] = handle } }
    }

    /** What the board is made of, as the setup says it or as usual for its layers. */
    val stackup: Stackup by lazy(LazyThreadSafetyMode.PUBLICATION) { setup.stackup ?: Stackup.usual(layers.enabled, setup.thickness) }

    inline fun <reified T : BoardItem> all(): List<T> =
        ArrayList<T>().also { list -> items.forEach { _, item -> if (item is T) list += item } }

    fun copy(
        items: Table<BoardItem> = this.items,
        nets: Nets = this.nets,
        layers: BoardLayers = this.layers,
        setup: BoardSetup = this.setup,
        paper: Paper = this.paper,
        titleBlock: TitleBlock = this.titleBlock,
        variables: Map<String, String> = this.variables,
        variants: Map<String, String> = this.variants,
        embedded: EmbeddedFiles = this.embedded,
    ): Board = Board(items, nets, layers, setup, paper, titleBlock, variables, variants, embedded, hasOldTeardrops)
        .also { it.taken = taken }

    /** This board, which last matched its schematic as [taken] says. */
    @ChangesWhatWasTaken
    fun withTaken(taken: Taken): Board = copy().also { it.taken = taken }

    inline fun edited(change: Table.Editor<BoardItem>.() -> Unit): Board = copy(items = items.edited(change))
}
