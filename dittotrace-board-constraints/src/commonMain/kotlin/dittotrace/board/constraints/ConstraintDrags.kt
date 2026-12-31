package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.snapping.SnapPlace
import dittotrace.snapping.SnapResult
import dittotrace.snapping.SnapTrial
import dittotrace.snapping.isMetBy
import dittotrace.snapping.meetingPlace

/**
 * The part of a drag that all kinds have in common: a [model] that each step begins anew from where the drag began, so that no error
 * adds up. [board] is as the last step left it.
 */
internal class DragState(var board: Board, val model: ConstraintModel) {
    /** How things were on the board. */
    private var onBoard = model.snapshot()

    /** The same, with dimensions brought to what they are bound to. */
    private var base = onBoard

    /** Whether the constraints did not even hold before anything was dragged. */
    var isBroken: Boolean

    init {
        model.bringDimensions()
        base = model.snapshot()
        isBroken = !model.isMet()
    }

    fun rewind() = model.restore(base)

    /** Lets the next step begin where things are now. */
    fun keep() {
        base = model.snapshot()
        onBoard = base
    }

    fun apply(changed: MutableCollection<Uuid>? = null): Board {
        board = board.with(model, changed)
        return board
    }

    fun takeBack() {
        model.restore(onBoard)
        apply()
        rewind()
    }

    companion object {
        /** Null where no constraint is about any of [seeds]. */
        fun of(board: Board, seeds: Iterable<Uuid>): DragState? {
            val clusters = ConstraintGraph(board).clusters(seeds)
            val cluster = Cluster(clusters.flatMap { it.items }, clusters.flatMap { it.constraints })
            if (cluster.items.isEmpty()) return null
            return ConstraintModel(cluster).takeIf { !it.isEmpty }?.let { DragState(board, it) }
        }
    }
}

/** A drag of the place [dragged] on a constrained item, for many steps one after the other. */
class AnchorDrag private constructor(private val state: DragState, private val dragged: Constraint.Member) {
    /** The board as the last step left it. */
    val board: Board get() = state.board

    /** Whether the constraints did not hold before the drag. Then nothing can be dragged. */
    val isBroken: Boolean get() = state.isBroken

    /** Drags to [to] by [options], of which the fixed items and the kept shape do not count here. Where it can not, all goes back. */
    fun dragTo(to: Point, options: DragOptions = DragOptions()): Solution {
        state.rewind()
        if (isBroken) {
            state.takeBack()
            return Solution(board, state = state.model.state())
        }
        if (!state.model.drag(dragged, to, options.isSteady, options.edited, options.together, leads = options.leads)) {
            state.takeBack()
            return Solution(board)
        }
        val changed = LinkedHashSet<Uuid>()
        state.apply(changed)
        state.keep()
        return Solution(board, true, state.model.state(), changed)
    }

    /** Whether the place can get to exactly [target]. */
    fun canReach(target: Point): Boolean {
        if (isBroken) return false
        state.rewind()
        val model = state.model
        val isReached = model.drag(dragged, target) && model.positionOf(dragged) == target && model.isMetWhenRounded()
        state.rewind()
        return isReached
    }

    /** Tries what the place can snap to together with the constraints. */
    val snapping: SnapTrial = SnapTrial { from, candidates ->
        if (!isBroken && candidates.isEmpty()) SnapResult(SnapResult.Status.OK, from) else snapped(from, candidates.map { it.place })
    }

    private fun snapped(from: Point, places: List<SnapPlace>): SnapResult {
        if (isBroken) return SnapResult(SnapResult.Status.BASE_CONFLICT, from)
        state.rewind()
        val model = state.model
        val at = if (model.snap(dragged, places, from)) model.positionOf(dragged) else null
        val isMet = at != null && places.all { it.isMetBy(at) } && model.isMetWhenRounded()
        state.rewind()
        return if (isMet) places.met(at) else SnapResult(SnapResult.Status.IMPOSSIBLE, from)
    }

    companion object {
        /** Begins a drag, null where no constraint is about the item of [dragged]. */
        fun of(board: Board, dragged: Constraint.Member): AnchorDrag? =
            DragState.of(board, listOf(dragged.id))?.let { AnchorDrag(it, dragged) }
    }
}

/** A move of whole shapes that keeps the constraints on them. */
class ShapesMove private constructor(private val state: DragState, private val moved: Set<Uuid>) {
    val board: Board get() = state.board
    val isBroken: Boolean get() = state.isBroken

    /** Moves the shapes by [way] from where the move began. Null where the constraints do not let them. */
    fun moveBy(way: Point): Solution? {
        if (isBroken && !state.model.isFreeWith(moved)) return null
        state.rewind()
        if (!state.model.move(moved, way)) {
            state.rewind()
            return null
        }
        val changed = LinkedHashSet<Uuid>()
        return Solution(state.apply(changed), isSolved = true, changed = changed)
    }

    fun canMoveBy(way: Point): Boolean {
        if (isBroken) return false
        state.rewind()
        return state.model.move(moved, way).also { state.rewind() }
    }

    /** Tries what the shapes, which were taken hold of at [grip], can snap to together with the constraints. */
    fun snapping(grip: Point): SnapTrial = SnapTrial { from, candidates ->
        val places = candidates.map { it.place }
        if (isBroken) return@SnapTrial SnapResult(SnapResult.Status.BASE_CONFLICT, from)
        val canStay by lazy { canMoveBy(Point.ZERO) }
        val asItIs = meetingPlace(grip, places)?.takeIf { places.isNotEmpty() && it.at == grip && canStay }
        asItIs ?: snapped(grip, from, places)?.let { places.met(it) }
            ?: if (places.isEmpty() && canStay) places.met(grip) else SnapResult(SnapResult.Status.IMPOSSIBLE, from)
    }

    private fun snapped(grip: Point, from: Point, places: List<SnapPlace>): Point? {
        state.rewind()
        val at = state.model.snapWhole(moved, grip, places, from)
        state.rewind()
        return at?.takeIf { places.all { place -> place.isMetBy(at) } && canMoveBy(at - grip) }
    }

    companion object {
        /** Begins to move the items [ids], null where no constraint is about them or those that are constrained are not all shapes. */
        fun of(board: Board, ids: Set<Uuid>): ShapesMove? {
            val state = DragState.of(board, ids) ?: return null
            val moved = ids.filterTo(LinkedHashSet()) { it in state.model }
            return if (moved.any { board.constrainable(it)?.item !is BoardShape }) null else ShapesMove(state, moved)
        }
    }
}

/** A move of whole items and of single places on others at once. */
class BlockMove private constructor(private val state: DragState) {
    val board: Board get() = state.board
    val isBroken: Boolean get() = state.isBroken

    /** Brings each of [pins] to its point and moves the items [ids] by [way], from where things were as the move began. */
    fun move(pins: List<Pair<Constraint.Member, Point>>, ids: Set<Uuid>, way: Point): Pair<BlockOutcome, Solution> {
        if (isBroken) return BlockOutcome.FREE to Solution(board)
        state.rewind()
        val outcome = state.model.moveBlock(pins, ids, way)
        if (outcome != BlockOutcome.DONE) {
            state.rewind()
            return outcome to Solution(board)
        }
        val changed = LinkedHashSet<Uuid>()
        return outcome to Solution(state.apply(changed), isSolved = true, changed = changed)
    }

    companion object {
        /** Begins to move some of the items [ids]. Constraints that do not hold even now are left alone. */
        fun of(board: Board, ids: Set<Uuid>): BlockMove? {
            val state = DragState.of(board, ids) ?: return null
            if (state.isBroken && state.model.dropBroken()) state.isBroken = !state.model.isMet()
            return BlockMove(state)
        }
    }
}

private fun List<SnapPlace>.met(at: Point) = SnapResult(SnapResult.Status.OK, at, maxOf(0, 2 - sumOf { it.taken }))
