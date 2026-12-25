package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.ReferencePoint
import dittotrace.board.Zone
import dittotrace.board.constraints.BlockMove
import dittotrace.board.constraints.BlockOutcome
import dittotrace.board.find
import dittotrace.board.moved
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.routing.Router
import dittotrace.routing.RoutingSettings

/** Why a block can not be dragged, or not to where it is wanted. */
enum class BlockRefusal {
    /** Nothing of the selection can be moved. */
    NOTHING_THERE,

    /** An item of the selection can not be dragged in a block. */
    NOT_DRAGGABLE,

    /** An item of the selection is locked. */
    LOCKED,

    /** A line that joins the block is locked. */
    NEIGHBOUR_LOCKED,

    /** The router can not drag the tracks, vias and pads. */
    NOT_ROUTABLE,

    /** The constraints do not let the block go there. */
    CONSTRAINED,

    /** The outline of a zone would cross itself or its holes. */
    BREAKS_ZONE,

    /** The edge of the board would not be closed any more. */
    BREAKS_OUTLINE,

    /** The tracks would be too close to something. */
    BREAKS_RULES,
}

/** How blocks are dragged. */
data class BlockOptions(
    val movesLocked: Boolean = false,
    /** Whether the board is a footprint that is edited. Nothing is routed there. */
    val isInEditor: Boolean = false,
    val routing: RoutingSettings = RoutingSettings(),
)

/** A [board] with the block moved, or why there is none. */
class BlockResult(val board: Board?, val refusal: BlockRefusal? = null)

/** The beginning of a [drag], or why there is none, with the item that is [inTheWay] where it is one. */
class BlockStart(val drag: BlockDrag?, val refusal: BlockRefusal? = null, val inTheWay: ItemKey? = null)

/**
 * A drag of a whole selection. Of items with chosen handles only these move, all others move whole. Lines and arcs that join them come
 * along, tracks are routed after them, and constraints are kept. Each step begins from the board as it was.
 */
class BlockDrag private constructor(private val parts: Parts, private val options: BlockOptions, private val at: Point) {
    /** What moves, and how. */
    internal class Parts(
        val board: Board,
        val whole: List<ItemKey>,
        val reshaped: Map<Int, Set<HandleId>>,
        val followers: List<Follower>,
        val router: Router?,
    ) {
        /** The items of the board of which some part moves. */
        val touched: Set<Int> = whole.mapTo(LinkedHashSet()) { it.handle } + reshaped.keys + followers.map { it.end.handle }
    }

    private val board get() = parts.board
    private val handles: Map<Int, ItemHandles> = parts.reshaped.keys.associateWith { checkNotNull(board.items[it].handles()) }
    private val check = BlockCheck(board, parts.touched, options.isInEditor)

    /** The ids of what moves whole, with the parts of footprints. */
    private val carried: Set<Uuid> = buildSet {
        for (key in parts.whole + parts.followers.filter { it.isWhole }.map { ItemKey(it.end.handle) }) {
            val item = checkNotNull(board.items.find(key))
            add(item.id)
            if (item is Footprint) (item.pads + item.drawings).forEach { add(it.id) }
        }
    }

    private val constraints: BlockMove? = parts.touched.map { board.items[it].id }.filterTo(HashSet()) { board.isConstrained(it) }
        .takeIf { it.isNotEmpty() }?.let { BlockMove.of(board, it) }

    /** The router with the tracks under way, null where nothing is routed. Its changes are not on the board before the end. */
    val router: Router? get() = parts.router

    /** The board with the block moved by [way] from where it was, but for the tracks. */
    fun moveBy(way: Point): BlockResult {
        router?.move(at + way)
        val moved = board.edited {
            for (key in parts.whole) set(key.handle, get(key.handle).with(key, way))
            for ((item, ids) in parts.reshaped) set(item, handles.getValue(item).shifted(ids, way))
            for (follower in parts.followers) set(follower.end.handle, get(follower.end.handle).following(follower, way))
        }
        return if (constraints == null) BlockResult(moved) else moved.withConstraintsKept(constraints, way)
    }

    /** The board with the block moved by [way] and its tracks routed, if that breaks nothing. Rules may be broken with [isForced]. */
    fun finish(way: Point, isForced: Boolean = false): BlockResult {
        val result = moveBy(way)
        val moved = result.board ?: return result
        check.fault(moved)?.let { return BlockResult(null, it) }
        val router = router
        if (router != null && !router.fix(at + way, isLast = isForced)) return BlockResult(null, BlockRefusal.BREAKS_RULES)
        val routed = router?.commit() ?: board
        return BlockResult(
            routed.edited {
                moved.items.changesSince(board.items) { handle, _, item ->
                    if (item != null) set(handle, if (handle in parts.reshaped) item.withoutEmptySides() else item)
                }
            },
        )
    }

    /** Drops the drag. */
    fun cancel() {
        router?.stop()
    }

    private fun Board.withConstraintsKept(constraints: BlockMove, way: Point): BlockResult {
        val pins = ArrayList<Pair<Constraint.Member, Point>>()
        for ((item, ids) in parts.reshaped) {
            val shape = items[item] as? BoardShape ?: continue
            ids.flatMap { shape.cornersOf(it) }.distinct().mapNotNull(shape::anchorOf).mapTo(pins) { it.of(shape) to it.at }
        }
        for ((end, isWhole) in parts.followers) {
            if (isWhole) continue
            val anchor = if (end.isStart) Constraint.Anchor.START else Constraint.Anchor.END
            pins += Constraint.Member(items[end.handle].id, anchor) to end.at + way
        }
        val (outcome, solution) = constraints.move(pins, carried, way)
        return when (outcome) {
            BlockOutcome.FREE -> BlockResult(this)
            BlockOutcome.REFUSED -> BlockResult(null, BlockRefusal.CONSTRAINED)
            BlockOutcome.DONE -> BlockResult(
                edited { solution.board.items.changesSince(board.items) { handle, _, item -> if (item != null) set(handle, item) } },
            )
        }
    }

    /** The corners that move with the handle [id]: both ends of the side of a polygon. */
    private fun BoardShape.cornersOf(id: HandleId): List<HandleId> {
        val corners = (figure as? Figure.Polygon)?.line?.size?.takeIf { id.isSide } ?: return listOf(id)
        return listOf(HandleId(id.index), HandleId((id.index + 1) % corners))
    }

    private fun BoardItem.following(follower: Follower, way: Point): BoardItem {
        val figure = (this as BoardShape).figure
        if (follower.isWhole || figure !is Figure.Segment) return moved(way)
        val to = follower.end.at + way
        return copy(graphic = graphic.copy(figure = if (follower.end.isStart) figure.copy(start = to) else figure.copy(end = to)))
    }

    companion object {
        /**
         * Begins to drag [selection], held at [at], on the board of [book]. The handles [picked] are those that move of items that
         * change their form.
         */
        fun start(
            book: RuleBook,
            selection: List<ItemKey>,
            picked: Set<PickedHandle>,
            at: Point,
            options: BlockOptions = BlockOptions(),
        ): BlockStart = BlockSetup(book, options, at).start(selection, picked)

        internal fun of(parts: Parts, options: BlockOptions, at: Point) = BlockDrag(parts, options, at)
    }
}

/** This item of a board with the part [key] of it moved by [way], or the whole. */
private fun BoardItem.with(key: ItemKey, way: Point): BoardItem {
    if (key.part == ItemKey.Part.WHOLE || this !is Footprint) return moved(way)
    val own = transform.run { undo(way) - undo(Point.ZERO) }
    fun <T> List<T>.with(change: (T) -> T) = mapIndexed { i, item -> if (i == key.index) change(item) else item }
    return when (key.part) {
        ItemKey.Part.PAD -> copy(pads = pads.with { it.copy(at = it.at + own) })
        ItemKey.Part.FIELD -> copy(fields = fields.with { it.copy(text = it.text.moved(own) as BoardText) })
        ItemKey.Part.DRAWING -> copy(drawings = drawings.with { it.moved(own) as BoardDrawing })
        ItemKey.Part.ZONE -> copy(zones = zones.with { it.moved(own) as Zone })
        else -> copy(points = points.with { it.moved(own) as ReferencePoint })
    }
}

/** Finds out what all moves with a selection. */
private class BlockSetup(private val book: RuleBook, private val options: BlockOptions, private val at: Point) {
    private val board = book.facts.board

    private fun kindOf(key: ItemKey): DragKind =
        checkNotNull(board.items.find(key)).dragKind(isPart = key.part != ItemKey.Part.WHOLE, isInEditor = options.isInEditor)

    private fun isLocked(key: ItemKey) =
        !options.movesLocked && (board.items[key.handle].isLocked || board.items.find(key)?.isLocked == true)

    fun start(selection: List<ItemKey>, picked: Set<PickedHandle>): BlockStart {
        val keys = board.dragged(selection)
        val reshaped = picked.groupBy({ it.item }, { it.id }).mapValues { it.value.toSet() }
        val all = (keys + reshaped.keys.map { ItemKey(it) }).distinct()
        val refusal = when {
            all.isEmpty() -> BlockStart(null, BlockRefusal.NOTHING_THERE)
            else -> all.firstOrNull { !isDraggable(it, it.handle in reshaped) }?.let { BlockStart(null, BlockRefusal.NOT_DRAGGABLE, it) }
                ?: all.firstOrNull(::isLocked)?.let { BlockStart(null, BlockRefusal.LOCKED, it) }
        }
        return refusal ?: begin(all, reshaped)
    }

    private fun isDraggable(key: ItemKey, isReshaped: Boolean): Boolean {
        val kind = kindOf(key)
        if (isReshaped) return key.part == ItemKey.Part.WHOLE && kind == DragKind.RESHAPED
        val isHeldPad = key.part == ItemKey.Part.PAD && !options.isInEditor && board.isConstrained(checkNotNull(board.items.find(key)).id)
        return kind != DragKind.FIXED && !isHeldPad
    }

    private fun begin(all: List<ItemKey>, reshaped: Map<Int, Set<HandleId>>): BlockStart {
        val whole = all.filter { it.handle !in reshaped }
        val moved = whole.flatMap { endsOf(it.handle) } + reshaped.flatMap { (item, ids) ->
            endsOf(item).filter { HandleId(if (it.isStart) 0 else 1) in ids }
        }
        val followers = board.followersOf(moved, all.mapTo(HashSet()) { it.handle })
        followers.map { ItemKey(it.end.handle) }.firstOrNull(::isLocked)?.let {
            return BlockStart(
                null,
                BlockRefusal.NEIGHBOUR_LOCKED,
                it,
            )
        }
        val routed = whole.filter { kindOf(it) == DragKind.ROUTED }
        val router = if (routed.isEmpty()) null else routerFor(whole) ?: return BlockStart(null, BlockRefusal.NOT_ROUTABLE)
        // The router puts tracks and vias on the board itself.
        val carried = whole.filter { it !in routed || it.part != ItemKey.Part.WHOLE || board.items[it.handle] is Footprint }
        return BlockStart(BlockDrag.of(BlockDrag.Parts(board, carried, reshaped, followers, router), options, at))
    }

    private fun endsOf(handle: Int): List<LineEnd> = (board.items[handle] as? BoardShape)?.ends(handle).orEmpty()

    /** The router that drags [keys]; what is not a track moves along with them there too. */
    private fun routerFor(keys: List<ItemKey>): Router? {
        val placed: List<PlacedItem> = keys.mapNotNull { book.facts.view[it] }
        val router = Router(book, options.routing)
        return router.takeIf { it.startDrag(at, placed, asBlock = true) == null }
    }
}
