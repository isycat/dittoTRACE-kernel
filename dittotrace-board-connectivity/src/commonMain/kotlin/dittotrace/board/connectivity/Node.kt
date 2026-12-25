package dittotrace.board.connectivity

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.CURVE_ERROR
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.ZoneStyle
import dittotrace.board.box
import dittotrace.board.clearedWidth
import dittotrace.board.hole
import dittotrace.board.joints
import dittotrace.board.ring
import dittotrace.board.shape
import dittotrace.drawing.box
import dittotrace.drawing.shapes
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.NoShape
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.geometry.Shape
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Copper that is one piece wherever it goes: a pad, a track, a via, a shape, or one island of the fill of a zone. */
sealed class Node(
    /** The item of the board that the copper is of. */
    val key: ItemKey,
    val net: Int,
    /** The copper layers of the board that the node is on. */
    val layers: LayerSet,
    val box: Box,
) : Comparable<Node> {
    /** Where others join the node. */
    abstract val joints: List<Point>

    /** Whether the net follows from what the node is joined to. */
    open val followsNet: Boolean get() = true

    /** Orders zones before tracks and vias, those before pads, and shapes last. */
    protected abstract val kind: Int

    protected open val place: Int get() = 0

    /** The copper on [layer], of which a ring that depends on what is joined there is no part. */
    internal abstract fun copper(layer: Layer): Shape

    /** The copper on [layer] with its ring. */
    internal open fun ringed(layer: Layer): Shape = copper(layer)

    /** Whether [p] is on the copper of any layer or not further than [accuracy] from it. */
    abstract fun covers(p: Point, accuracy: Int = 0): Boolean

    internal abstract fun withNet(net: Int): Node

    override fun compareTo(other: Node): Int = compareValuesBy(this, other, { it.kind }, { it.key }, { it.place })

    override fun toString(): String = "${this::class.simpleName} $key on $layers"

    class Island internal constructor(
        key: ItemKey,
        net: Int,
        val layer: Layer,
        /** The number of the polygon in the fill. */
        val number: Int,
        private val piece: ZoneFill.Piece,
        val isThieving: Boolean,
    ) : Node(key, net, LayerSet.of(layer), piece.area.box) {
        val area: PolygonSet get() = piece.area
        internal val index: RowIndex get() = piece.index
        override val joints: List<Point> get() = emptyList()
        override val followsNet: Boolean get() = false
        override val kind: Int get() = 0
        override val place: Int get() = (layer.id shl NUMBER_BITS) or number
        override fun copper(layer: Layer): Shape = area
        override fun covers(p: Point, accuracy: Int): Boolean = if (accuracy == 0) index.covers(p) else area.collides(p, accuracy)
        override fun withNet(net: Int): Node = Island(key, net, layer, number, piece, isThieving)
    }

    class TrackNode internal constructor(key: ItemKey, net: Int, val track: Track, private val shape: Shape) :
        Node(key, net, LayerSet.of(track.layer), shape.box) {
        override val joints: List<Point> get() = listOf(track.start, track.end)
        override val kind: Int get() = 1
        override fun copper(layer: Layer): Shape = shape
        override fun covers(p: Point, accuracy: Int): Boolean = shape.contains(p, accuracy)
        override fun withNet(net: Int): Node = TrackNode(key, net, track, shape)
    }

    /** A node that goes through the board. */
    sealed class Through(key: ItemKey, net: Int, layers: LayerSet, box: Box) : Node(key, net, layers, box) {
        /** Layers where drilling from a side has taken the copper, so that no zone can join it. */
        internal abstract val cleared: LayerSet

        /** Whether a zone may only pass on [layer], because the ring there was left out when it was filled. */
        internal abstract fun isPassedByZones(layer: Layer): Boolean
    }

    class ViaNode internal constructor(key: ItemKey, net: Int, val via: Via, layers: LayerSet, override val cleared: LayerSet) :
        Through(key, net, layers, via.box) {
        override val joints: List<Point> get() = listOf(via.at)
        override val followsNet: Boolean get() = !via.isFree
        override val kind: Int get() = 1
        override fun isPassedByZones(layer: Layer): Boolean =
            via.stack.isRingOptional(layer) && via.zoneLayers.let { it != null && layer !in it }
        override fun copper(layer: Layer): Shape = if (via.stack.isRingOptional(layer)) via.hole else via.ring(layer)
        override fun ringed(layer: Layer): Shape = via.ring(layer)
        override fun covers(p: Point, accuracy: Int): Boolean = via.stack.shapes.keys.any { via.ring(it).collides(p, accuracy) }
        override fun withNet(net: Int): Node = ViaNode(key, net, via, layers, cleared)
    }

    class PadNode internal constructor(
        key: ItemKey,
        net: Int,
        val pad: PlacedPad,
        layers: LayerSet,
        override val cleared: LayerSet,
        /** Whether nothing in the design says what the pad is joined to. */
        val isFree: Boolean,
    ) : Through(key, net, layers, pad.box) {
        override val joints: List<Point> get() = pad.centers
        override val followsNet: Boolean get() = false
        override val kind: Int get() = 2
        private val isPlated: Boolean get() = pad.pad.kind == Pad.Kind.PLATED_HOLE
        private val stack get() = pad.pad.stack
        override fun isPassedByZones(layer: Layer): Boolean =
            stack.isRingOptional(layer) && pad.pad.zoneLayers.let { it != null && layer !in it }
        override fun copper(layer: Layer): Shape = if (isPlated && stack.isRingOptional(layer)) pad.hole ?: NoShape else pad.shape(layer)
        override fun ringed(layer: Layer): Shape = pad.shape(layer)
        override fun covers(p: Point, accuracy: Int): Boolean = pad.covers(p, accuracy)
        override fun withNet(net: Int): Node = PadNode(key, net, pad, layers, cleared, isFree)
    }

    class ShapeNode internal constructor(key: ItemKey, net: Int, val shape: BoardShape, private val copper: Shape) :
        Node(key, net, LayerSet.of(shape.layer), shape.graphic.box) {
        override val joints: List<Point> get() = shape.joints
        override val kind: Int get() = 3
        override fun copper(layer: Layer): Shape = copper
        override fun covers(p: Point, accuracy: Int): Boolean = copper.collides(p, accuracy)
        override fun withNet(net: Int): Node = ShapeNode(key, net, shape, copper)
    }

    private companion object {
        const val NUMBER_BITS = 24
    }
}

/** The nodes of the item [board] has under [handle]. */
internal fun nodesOf(board: Board, handle: Int): List<Node> {
    val enabled = board.layers.enabled.copper
    val key = ItemKey(handle)
    return when (val item = board.items.find(handle)) {
        is Track -> if (item.layer in enabled) listOf(Node.TrackNode(key, item.net, item, item.shape())) else emptyList()
        is Via -> (item.layers and enabled).let {
            listOf(Node.ViaNode(key, item.net, item, it, it.clearedOf { layer -> item.stack.clearedWidth(layer, board) }))
        }
        is Footprint -> padNodes(board, handle, item, enabled)
        is BoardShape -> if (item.layer in enabled) {
            listOf(Node.ShapeNode(key, item.net, item, CompoundShape(item.graphic.shapes(CURVE_ERROR))))
        } else {
            emptyList()
        }
        is Zone -> (item.layers and enabled).flatMap { layer ->
            item.fills[layer]?.pieces.orEmpty().mapIndexedNotNull { number, piece ->
                if (piece.area.isEmpty()) {
                    null
                } else {
                    Node.Island(
                        key,
                        item.net,
                        layer,
                        number,
                        piece,
                        item.style.mode == ZoneStyle.Mode.THIEVING,
                    )
                }
            }
        }
        else -> emptyList()
    }
}

private fun padNodes(board: Board, handle: Int, footprint: Footprint, enabled: LayerSet): List<Node> =
    footprint.placed.pads.mapIndexedNotNull { index, placed ->
        val pad = placed.pad
        val layers = pad.layers and enabled
        if (layers.isEmpty()) return@mapIndexedNotNull null
        val cleared = layers.clearedOf { pad.stack.clearedWidth(it, board) }
        val isFree = pad.pinType == "free" && board.nets.name(pad.net).substringAfterLast('/').startsWith("unconnected-(")
        Node.PadNode(ItemKey(handle, ItemKey.Part.PAD, index), pad.net, placed, layers, cleared, isFree)
    }

private inline fun LayerSet.clearedOf(width: (Layer) -> Int): LayerSet =
    fold(LayerSet.NONE) { set, layer -> if (width(layer) > 0) set + layer else set }
