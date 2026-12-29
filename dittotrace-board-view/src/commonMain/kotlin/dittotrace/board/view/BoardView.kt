package dittotrace.board.view

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.board.ReferencePoint
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.expressions.VariableText
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Table

/**
 * Where everything on a board is, layer by layer. After an edit, [of] makes the view of the new state from this one, with work
 * only for what the edit touched and for texts that ask about other items.
 */
class BoardView private constructor(
    val texts: BoardTexts,
    private val placed: Table<PlacedItem>,
    private val trees: Array<Lazy<BoxTree>>,
    private val drilled: Lazy<BoxTree>,
    /** The items whose texts have variables. */
    private val asking: Map<Int, Asking>,
) {
    val board: Board get() = texts.board

    constructor(texts: BoardTexts) : this(texts, placedItems(texts))

    private constructor(texts: BoardTexts, placed: Table<PlacedItem>) : this(
        texts,
        placed,
        Array(Layer.COUNT) {
            val layer = Layer(it)
            treeOf(placed) { item -> item.boxOn(layer) }
        },
        treeOf(placed) { it.drilledBox() },
        HashMap<Int, Asking>().also { all -> texts.board.items.forEach { handle, item -> item.asking()?.let { all[handle] = it } } },
    )

    /** The box around everything. */
    val box: Box by lazy { trees.fold(Box.EMPTY) { all, tree -> all.merged(tree.value.box) } }

    /** The item [key] names, or null where there is none or it has no shape. */
    operator fun get(key: ItemKey): PlacedItem? {
        val item = placed.find(key.handle) ?: return null
        return if (key.part == ItemKey.Part.WHOLE) item else (item as? FootprintItem)?.part(key)
    }

    /** Calls [action] with everything on [layer] whose box touches [box], footprints part by part and not as wholes. */
    fun forEach(layer: Layer, box: Box, action: (PlacedItem) -> Unit) {
        trees[layer.id].value.forEach(box) { handle ->
            val item = placed[handle]
            if (item !is FootprintItem) {
                action(item)
            } else {
                item.forEachPart(box) { part -> if (layer in part.layers) action(part) }
            }
        }
    }

    /** Calls [action] with each footprint where the box of all that it has on [layer] touches [box]. */
    fun forEachFootprint(layer: Layer, box: Box, action: (FootprintItem) -> Unit) =
        trees[layer.id].value.forEach(box) { handle -> (placed[handle] as? FootprintItem)?.let(action) }

    /** Calls [action] with everything that has a hole and whose box touches [box]. */
    fun forEachDrilled(box: Box, action: (PlacedItem) -> Unit) {
        drilled.value.forEach(box) { handle ->
            val item = placed[handle]
            if (item is FootprintItem) {
                item.forEachPart(box) { part -> if (part is PadItem && part.hole != null) action(part) }
            } else {
                action(item)
            }
        }
    }

    /** Calls [action] with each item that is not what it was in [older], an earlier view: its handle, what it was and what it is. */
    fun changesSince(older: BoardView, action: (Int, PlacedItem?, PlacedItem?) -> Unit) = placed.changesSince(older.placed, action)

    /** Calls [action] with every item, footprints both as wholes and part by part. */
    fun forEach(action: (PlacedItem) -> Unit) = placed.forEach { _, item ->
        action(item)
        if (item is FootprintItem) item.parts.forEach(action)
    }

    /** What is at [p], within [accuracy], on any of [layers]; the smallest first. Hidden texts are left out. */
    fun at(p: Point, accuracy: Int = 0, layers: LayerSet = LayerSet.ALL): List<PlacedItem> =
        found(Box(p.x, p.y, p.x, p.y).inflated(maxOf(accuracy, ZONE_REACH)), layers) { it.covers(p, accuracy) }

    /** What touches [area], or with [whole] is all in it. */
    fun inside(area: Box, whole: Boolean, layers: LayerSet = LayerSet.ALL): List<PlacedItem> = found(area, layers) { it.isIn(area, whole) }

    private inline fun found(area: Box, layers: LayerSet, crossinline test: (PlacedItem) -> Boolean): List<PlacedItem> {
        val found = LinkedHashMap<ItemKey, PlacedItem>()
        val footprints = HashSet<Int>()
        for (layer in layers) {
            trees[layer.id].value.forEach(area) { handle ->
                val item = placed[handle]
                val isNew = if (item is FootprintItem) footprints.add(handle) else item.key !in found
                if (isNew && test(item)) found[item.key] = item
                (item as? FootprintItem)?.forEachPart(area) { part ->
                    val isSeen = layer in part.layers && (part as? DrawnItem)?.isVisible != false
                    if (isSeen && part.key !in found && test(part)) found[part.key] = part
                }
            }
        }
        return found.values.sortedWith(compareBy({ it.box.width.toDouble() * it.box.height }, { it.key }))
    }

    /** The least that a text must ask for to be another one in [new] than on this board. */
    private fun leastAsking(new: Board): Asking = when {
        new.titleBlock != board.titleBlock || new.variables != board.variables -> Asking.BOARD
        new.layers != board.layers || new.variants != board.variants -> Asking.BOARD
        new.nets !== board.nets -> Asking.NETS
        else -> Asking.FOOTPRINTS
    }

    /** The items whose texts may read otherwise on [board], where [hasChanges] says if there are changed items. */
    private fun askingAgain(board: Board, texts: BoardTexts, hasChanges: Boolean): Set<Int> {
        val least = leastAsking(board)
        return when {
            least == Asking.FOOTPRINTS && !hasChanges -> emptySet()
            texts.hasNestedVariables -> asking.keys
            else -> asking.filterValues { it >= least }.keys
        }
    }

    /** The view of [board], a later state of this one's, with the same project and variant. */
    fun of(board: Board): BoardView {
        val texts = texts.of(board)
        val changed = LinkedHashMap<Int, Pair<PlacedItem?, PlacedItem?>>()
        val placed = placed.edited {
            fun change(handle: Int, item: BoardItem?) {
                val before = find(handle)
                val after = item?.let { texts.place(ItemKey(handle), it) }
                if (after != null) {
                    put(handle, after)
                } else if (before != null) {
                    remove(handle)
                }
                changed[handle] = before to after
            }
            board.items.changesSince(this@BoardView.board.items) { handle, _, after -> change(handle, after) }
            if (board.setup.vias != this@BoardView.board.setup.vias) {
                board.items.forEach { handle, item -> if (handle !in changed && item is Via) change(handle, item) }
            }
            for (handle in askingAgain(board, texts, changed.isNotEmpty()) - changed.keys) {
                board.items.find(handle)?.let {
                    change(handle, it)
                }
            }
        }
        val asking = asking.changed(changed)
        val trees = Array(Layer.COUNT) { number ->
            val old = trees[number]
            val layer = Layer(number)
            old.changed(placed, changed) { it.boxOn(layer) }
        }
        return BoardView(texts, placed, trees, drilled.changed(placed, changed) { it.drilledBox() }, asking)
    }

    private fun Map<Int, Asking>.changed(items: Map<Int, Pair<PlacedItem?, PlacedItem?>>): Map<Int, Asking> {
        val news = items.mapValues { (_, change) -> change.second?.item?.asking() }.filter { (handle, asking) -> get(handle) != asking }
        if (news.isEmpty()) return this
        return HashMap(this).also { all -> for ((handle, asking) in news) if (asking == null) all.remove(handle) else all[handle] = asking }
    }

    private inline fun Lazy<BoxTree>.changed(
        placed: Table<PlacedItem>,
        items: Map<Int, Pair<PlacedItem?, PlacedItem?>>,
        crossinline boxOf: (PlacedItem) -> Box?,
    ): Lazy<BoxTree> {
        if (!isInitialized()) return treeOf(placed) { boxOf(it) }
        // Filling copper changes most pads and vias, but not where they are.
        val moved = items.mapValues { (_, change) -> change.first?.let(boxOf) to change.second?.let(boxOf) }
            .filterValues { (before, after) -> before != after }
        if (moved.size > value.size / MOVED_AT_ONCE) return treeOf(placed) { boxOf(it) }
        var tree = value
        for ((handle, boxes) in moved) {
            boxes.first?.let { tree = tree.without(handle, it) }
            boxes.second?.let { tree = tree.with(handle, it) }
        }
        return lazyOf(tree)
    }

    private companion object {
        /** Zones are found from this far off their outline. */
        const val ZONE_REACH = 200_000

        /** Where more than one in so many boxes changed, all are sorted anew, which is faster then. */
        const val MOVED_AT_ONCE = 8

        fun placedItems(texts: BoardTexts): Table<PlacedItem> = Table<PlacedItem>().edited {
            texts.board.items.forEach { handle, item -> texts.place(ItemKey(handle), item)?.let { put(handle, it) } }
        }

        fun treeOf(placed: Table<PlacedItem>, boxOf: (PlacedItem) -> Box?): Lazy<BoxTree> = lazy {
            val boxes = ArrayList<Box>()
            val handles = ArrayList<Int>()
            placed.forEach { handle, item ->
                boxOf(item)?.let {
                    boxes += it
                    handles += handle
                }
            }
            BoxTree.of(boxes, handles.toIntArray())
        }

        /** The box of what the item has on [layer], or null where that is nothing. */
        fun PlacedItem.boxOn(layer: Layer): Box? {
            if (this !is FootprintItem) return if (layer in layers) box else null
            var box: Box? = null
            for (part in parts) if (layer in part.layers) box = box?.merged(part.box) ?: part.box
            return box
        }

        /** The box of all of the item that has a hole, or null where nothing has. */
        fun PlacedItem.drilledBox(): Box? {
            if (this !is FootprintItem) return if (hole == null) null else box
            var box: Box? = null
            for (pad in pads) if (pad.hole != null) box = box?.merged(pad.box) ?: pad.box
            return box
        }

        fun BoardTexts.place(key: ItemKey, item: BoardItem): PlacedItem? = when (item) {
            is Pad -> PadItem(key, null, PlacedPad(item, Transform()))
            is Track -> TrackItem(key, item)
            is Via -> ViaItem(key, item, item.layersWith(board.setup.vias))
            is Zone -> ZoneItem(key, item)
            is BoardDrawing -> form(item)?.let { DrawnItem(key, item, it) }
            is ReferencePoint -> DrawnItem(key, item, formOf(item))
            is Footprint -> FootprintItem(key, item, FootprintForm(item, this))
            is Group, is Constraint, is Generator -> null
        }
    }
}
